package com.masterenglish.api.modules.practice.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.api.BoundedCache;
import com.masterenglish.api.common.events.ContentEvents.MediaDescriptor;
import com.masterenglish.api.common.events.PracticeEvents.SealRef;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawGroup;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawMaterial;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawOption;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawQuestion;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Pure fail-fast integrity validator for source units before sealing (brief T2 §3.M5, docs/m05/02
 * §4: V-01..V-05, V-09, V-10, V-14..V-17).
 */
@Component
final class SourceIntegrityValidator {

    static final long MAX_AUDIO_BYTES = 20_971_520L;
    static final int MAX_SEAL_QUESTIONS = 200;
    private static final Set<String> P6_BLANKS = Set.of("b1", "b2", "b3", "b4");
    private static final Set<Integer> INSERT_POSITIONS = Set.of(1, 2, 3, 4);

    private final ObjectMapper objectMapper;
    private final BoundedCache<UnitValidationKey, List<String>> unitValidationCache =
            new BoundedCache<>();

    SourceIntegrityValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** V-17: total sealed questions must not exceed 200. */
    void validateTotalCount(int totalQuestions) {
        if (totalQuestions > MAX_SEAL_QUESTIONS) {
            throw new IllegalStateException(
                    "V-17: Sealed question count exceeds "
                            + MAX_SEAL_QUESTIONS
                            + ": "
                            + totalQuestions);
        }
    }

    /** Returns rule codes violated by this unit, or an empty list when valid. */
    List<String> validateUnit(RawUnit unit, Map<UUID, MediaDescriptor> media) {
        return unitValidationCache.getOrCompute(
                unitKey(unit, media), key -> computeUnitViolations(unit, media));
    }

    private List<String> computeUnitViolations(RawUnit unit, Map<UUID, MediaDescriptor> media) {
        Set<String> violations = new LinkedHashSet<>();
        RawGroup group = unit.group();
        List<RawQuestion> questions = unit.questions();

        if (questions.isEmpty()) {
            violations.add("V-14");
            return List.copyOf(violations);
        }

        // Parse and validate materials (group + question)
        Map<String, MaterialInfo> groupMaterials = new HashMap<>();
        List<String> groupBlankKeys = new ArrayList<>();
        Set<String> p3Speakers = new HashSet<>();
        boolean hasTranscript = false;

        if (group != null) {
            // attempt_group_snapshots_c5 can only store TOEIC groups.
            if (!"TOEIC".equals(group.category())) {
                violations.add("V-14");
            }
            for (RawMaterial m : group.materials()) {
                MaterialInfo info =
                        inspectMaterial(m, media, violations, groupBlankKeys, p3Speakers);
                if ("TRANSCRIPT".equals(m.materialType())) {
                    hasTranscript = true;
                }
                groupMaterials.put(m.materialKey(), info);
            }
            validateGroupPartRules(group, questions, media, hasTranscript, p3Speakers, violations);
            validateGroupBlanks(group, questions, groupBlankKeys, violations);
        }

        Integer groupPartNumber = group != null ? group.partNumber() : null;
        for (RawQuestion q : questions) {
            Map<String, MaterialInfo> availableMaterials = new HashMap<>(groupMaterials);
            List<String> ignoredBlanks = new ArrayList<>();
            Set<String> ignoredSpeakers = new HashSet<>();
            for (RawMaterial m : q.materials()) {
                // Question snapshots have no private slot, so these would vanish from results.
                if ("AFTER_SUBMIT".equals(m.visibility())) {
                    violations.add("V-14");
                }
                MaterialInfo info =
                        inspectMaterial(m, media, violations, ignoredBlanks, ignoredSpeakers);
                availableMaterials.put(m.materialKey(), info);
            }
            validateQuestionRules(q, groupPartNumber, media, availableMaterials, violations);
        }

        return List.copyOf(violations);
    }

    /** Validates a QUESTION_GROUP revision's category/part/material rules prior to publication. */
    List<String> validateGroupMaterialsOnly(RawGroup group, Map<UUID, MediaDescriptor> media) {
        Set<String> violations = new LinkedHashSet<>();
        List<String> blankKeys = new ArrayList<>();
        Set<String> p3Speakers = new HashSet<>();
        boolean hasTranscript = false;
        long audioCount = 0;

        for (RawMaterial m : group.materials()) {
            inspectMaterial(m, media, violations, blankKeys, p3Speakers);
            if ("TRANSCRIPT".equals(m.materialType())) {
                hasTranscript = true;
            }
            if ("AUDIO".equals(m.materialType())) {
                audioCount++;
            }
        }
        if ("TOEIC".equals(group.category())) {
            int part = group.partNumber() != null ? group.partNumber() : -1;
            switch (part) {
                case 3 -> {
                    if (audioCount != 1) {
                        violations.add("V-14");
                    }
                    if (!hasTranscript || (p3Speakers.size() != 2 && p3Speakers.size() != 3)) {
                        violations.add("V-09");
                    }
                }
                case 4 -> {
                    if (audioCount != 1) {
                        violations.add("V-14");
                    }
                }
                case 6 -> {
                    if (audioCount != 0) {
                        violations.add("V-14");
                    }
                    if (blankKeys.size() != 4 || !new HashSet<>(blankKeys).equals(P6_BLANKS)) {
                        violations.add("V-03");
                    }
                }
                case 7 -> {
                    if (audioCount != 0
                            || group.materials().stream().noneMatch(this::isPart7ReadingDocument)) {
                        violations.add("V-14");
                    }
                }
                default -> violations.add("V-14");
            }
        }
        return List.copyOf(violations);
    }

    /**
     * Validates a single question against its own materials and (if grouped) parent group's
     * materials during CMS publication, before sibling questions are all published.
     */
    List<String> validateQuestionForPublication(
            RawGroup group, RawQuestion q, Map<UUID, MediaDescriptor> media) {
        Set<String> violations = new LinkedHashSet<>();
        Map<String, MaterialInfo> availableMaterials = new HashMap<>();
        List<String> groupBlankKeys = new ArrayList<>();
        Set<String> ignoredSpeakers = new HashSet<>();

        if (group != null) {
            for (RawMaterial m : group.materials()) {
                MaterialInfo info =
                        inspectMaterial(m, media, violations, groupBlankKeys, ignoredSpeakers);
                availableMaterials.put(m.materialKey(), info);
            }
            if (Objects.equals(group.partNumber(), 6)
                    && (q.blankKey() == null || !groupBlankKeys.contains(q.blankKey()))) {
                violations.add("V-03");
            }
        }

        List<String> ignoredBlanks = new ArrayList<>();
        for (RawMaterial m : q.materials()) {
            if ("AFTER_SUBMIT".equals(m.visibility())) {
                violations.add("V-14");
            }
            MaterialInfo info =
                    inspectMaterial(m, media, violations, ignoredBlanks, ignoredSpeakers);
            availableMaterials.put(m.materialKey(), info);
        }
        Integer groupPart = group != null ? group.partNumber() : null;
        validateQuestionRules(q, groupPart, media, availableMaterials, violations);
        return List.copyOf(violations);
    }

    private MaterialInfo inspectMaterial(
            RawMaterial m,
            Map<UUID, MediaDescriptor> media,
            Set<String> violations,
            List<String> blankKeysOut,
            Set<String> speechSpeakersOut) {
        if ("TRANSCRIPT".equals(m.materialType()) && !"AFTER_SUBMIT".equals(m.visibility())) {
            violations.add("V-15");
        }
        if ("AUDIO".equals(m.materialType())) {
            if (!isValidAudio(m.mediaAssetId(), media)) {
                violations.add("V-14");
            }
        } else if ("IMAGE".equals(m.materialType())) {
            if (!isValidImage(m.mediaAssetId(), media)) {
                violations.add("V-14");
            }
        }

        JsonNode body = parseJson(m.bodyJson());
        if (body == null || !body.isObject()) {
            violations.add("V-14");
            return new MaterialInfo(m.materialType(), Set.of(), false);
        }

        Set<String> chatAnchors = new HashSet<>();
        boolean hasInserts = false;

        switch (m.materialType()) {
            case "TABLE" -> validateTable(body, violations);
            case "CHAT" -> validateChat(body, chatAnchors, violations);
            case "RICH_TEXT" -> hasInserts = validateRichText(body, blankKeysOut, violations);
            case "TRANSCRIPT" -> validateTranscript(body, speechSpeakersOut, violations);
            default -> {
                // AUDIO, IMAGE bodies checked by schema
            }
        }
        return new MaterialInfo(m.materialType(), chatAnchors, hasInserts);
    }

    private void validateTable(JsonNode body, Set<String> violations) {
        JsonNode headers = body.path("headers");
        JsonNode rows = body.path("rows");
        if (!headers.isArray() || headers.isEmpty() || !rows.isArray() || rows.isEmpty()) {
            violations.add("V-01");
            return;
        }
        int expectedCols = headers.size();
        for (JsonNode row : rows) {
            if (!row.isArray() || row.size() != expectedCols) {
                violations.add("V-01");
                return;
            }
        }
    }

    private void validateChat(JsonNode body, Set<String> anchorsOut, Set<String> violations) {
        JsonNode messages = body.path("messages");
        if (!messages.isArray()) {
            violations.add("V-02");
            return;
        }
        for (JsonNode msg : messages) {
            String anchor = msg.path("anchor").asText(null);
            if (anchor == null || anchor.isBlank() || !anchorsOut.add(anchor)) {
                violations.add("V-02");
            }
        }
    }

    private boolean validateRichText(
            JsonNode body, List<String> blankKeysOut, Set<String> violations) {
        List<Integer> insertPositions = new ArrayList<>();
        JsonNode blocks = body.path("blocks");
        if (blocks.isArray()) {
            for (JsonNode block : blocks) {
                String type = block.path("type").asText("");
                if ("list".equals(type)) {
                    JsonNode items = block.path("items");
                    if (items.isArray()) {
                        for (JsonNode item : items) {
                            scanInlines(item.path("inlines"), blankKeysOut, insertPositions);
                        }
                    }
                } else {
                    scanInlines(block.path("inlines"), blankKeysOut, insertPositions);
                }
            }
        }
        if (!insertPositions.isEmpty()) {
            Set<Integer> unique = new HashSet<>(insertPositions);
            if (insertPositions.size() != 4 || !unique.equals(INSERT_POSITIONS)) {
                violations.add("V-04");
            }
            return true;
        }
        return false;
    }

    private static void scanInlines(
            JsonNode inlines, List<String> blankKeysOut, List<Integer> insertPositionsOut) {
        if (!inlines.isArray()) {
            return;
        }
        for (JsonNode node : inlines) {
            String type = node.path("type").asText("");
            if ("blank".equals(type)) {
                String key = node.path("blank_key").asText(null);
                if (key != null) {
                    blankKeysOut.add(key);
                }
            } else if ("insert".equals(type)) {
                insertPositionsOut.add(
                        node.path("position").isInt() ? node.path("position").asInt() : -1);
            }
        }
    }

    private void validateTranscript(
            JsonNode body, Set<String> speechSpeakersOut, Set<String> violations) {
        JsonNode segments = body.path("segments");
        if (!segments.isArray()) {
            violations.add("V-10");
            return;
        }
        for (JsonNode seg : segments) {
            if (!"speech".equals(seg.path("type").asText(""))) {
                continue;
            }
            String speaker = seg.path("speaker").asText("");
            if (isConversationSpeaker(speaker)) {
                speechSpeakersOut.add(speaker);
            }
            JsonNode startNode = seg.get("start_ms");
            JsonNode endNode = seg.get("end_ms");
            if (startNode != null
                    && !startNode.isNull()
                    && endNode != null
                    && !endNode.isNull()
                    && endNode.asLong() <= startNode.asLong()) {
                violations.add("V-10");
            }
        }
    }

    private void validateGroupPartRules(
            RawGroup group,
            List<RawQuestion> questions,
            Map<UUID, MediaDescriptor> media,
            boolean hasTranscript,
            Set<String> p3Speakers,
            Set<String> violations) {
        if (!"TOEIC".equals(group.category())) {
            return;
        }
        long audioCount =
                group.materials().stream().filter(m -> "AUDIO".equals(m.materialType())).count();
        switch (group.partNumber()) {
            case 3 -> {
                if (audioCount != 1 || questions.size() != 3) {
                    violations.add("V-14");
                }
                if (!hasTranscript || (p3Speakers.size() != 2 && p3Speakers.size() != 3)) {
                    violations.add("V-09");
                }
            }
            case 4 -> {
                if (audioCount != 1 || questions.size() != 3) {
                    violations.add("V-14");
                }
            }
            case 6 -> {
                if (audioCount != 0 || questions.size() != 4) {
                    violations.add("V-14");
                }
            }
            case 7 -> {
                if (audioCount != 0
                        || questions.size() < 2
                        || questions.size() > 5
                        || group.materials().stream().noneMatch(this::isPart7ReadingDocument)) {
                    violations.add("V-14");
                }
            }
            default -> violations.add("V-14");
        }
    }

    private void validateGroupBlanks(
            RawGroup group,
            List<RawQuestion> questions,
            List<String> materialBlanks,
            Set<String> violations) {
        List<String> questionBlanks =
                questions.stream().map(RawQuestion::blankKey).filter(k -> k != null).toList();
        Set<String> matSet = new HashSet<>(materialBlanks);
        Set<String> qSet = new HashSet<>(questionBlanks);

        if (Objects.equals(group.partNumber(), 6)) {
            if (materialBlanks.size() != 4
                    || questionBlanks.size() != 4
                    || !matSet.equals(P6_BLANKS)
                    || !qSet.equals(P6_BLANKS)) {
                violations.add("V-03");
            }
        } else if (materialBlanks.size() != matSet.size()
                || questionBlanks.size() != qSet.size()
                || !matSet.equals(qSet)) {
            violations.add("V-03");
        }
    }

    private void validateQuestionRules(
            RawQuestion q,
            Integer groupPartNumber,
            Map<UUID, MediaDescriptor> media,
            Map<String, MaterialInfo> availableMaterials,
            Set<String> violations) {
        boolean inGroup = groupPartNumber != null;
        // V-16: exactly one correct option
        long correctCount = q.options().stream().filter(RawOption::correct).count();
        if (correctCount != 1) {
            violations.add("V-16");
        }

        // V-14: AUDIO placement & part rules
        long qAudioCount =
                q.materials().stream().filter(m -> "AUDIO".equals(m.materialType())).count();
        long qImageCount =
                q.materials().stream().filter(m -> "IMAGE".equals(m.materialType())).count();

        int toeicPart =
                "TOEIC".equals(q.category()) && q.partNumber() != null ? q.partNumber() : -1;
        boolean promptRequired =
                switch (q.category()) {
                    case "TOEIC" ->
                            toeicPart == 3 || toeicPart == 4 || toeicPart == 5 || toeicPart == 7;
                    case "VOCABULARY" -> !"LISTEN_AND_CHOOSE".equals(q.practiceMode());
                    default -> true;
                };
        if (promptRequired && isBlank(q.prompt())) {
            violations.add("V-13");
        }

        if ("TOEIC".equals(q.category())) {
            int part = toeicPart;
            if (inGroup && !Objects.equals(groupPartNumber, q.partNumber())) {
                violations.add("V-14");
            }
            if (part >= 3 && part <= 7 && q.options().size() != 4) {
                violations.add("V-14");
            }
            switch (part) {
                case 1 -> {
                    if (inGroup
                            || q.options().size() != 4
                            || !"FIXED".equals(q.optionOrder())
                            || qImageCount != 1
                            || qAudioCount != 1
                            || !allOptionsHaveSpeaker(q.options())) {
                        violations.add("V-14");
                    }
                }
                case 2 -> {
                    if (inGroup
                            || q.options().size() != 3
                            || !"FIXED".equals(q.optionOrder())
                            || qAudioCount != 1
                            || isBlank(q.promptTranscript())
                            || isBlank(q.promptSpeaker())
                            || !allOptionsHaveSpeaker(q.options())) {
                        violations.add("V-14");
                    }
                }
                case 3, 4 -> {
                    if (!inGroup || qAudioCount != 0) {
                        violations.add("V-14");
                    }
                }
                case 5 -> {
                    if (inGroup || qAudioCount != 0) {
                        violations.add("V-14");
                    }
                }
                case 6, 7 -> {
                    if (!inGroup || qAudioCount != 0) {
                        violations.add("V-14");
                    }
                }
                default -> violations.add("V-14");
            }
        } else {
            if (q.options().size() < 2) {
                violations.add("V-14");
            }
            if ("VOCABULARY".equals(q.category())) {
                boolean translation =
                        "TRANSLATE_EN_VI".equals(q.practiceMode())
                                || "TRANSLATE_VI_EN".equals(q.practiceMode());
                if (translation && q.options().size() != 4) {
                    violations.add("V-14");
                }
                boolean listening = "LISTEN_AND_CHOOSE".equals(q.practiceMode());
                if (listening != (qAudioCount > 0)) {
                    violations.add("V-14");
                }
            } else if (qAudioCount > 0) {
                violations.add("V-14");
            }
        }

        // V-05: refs & evidence resolve
        validateRefs(q.refs(), availableMaterials, violations);
        validateRefs(q.evidence(), availableMaterials, violations);
        if ("INSERTION_POSITION".equals(q.questionKind())) {
            boolean pointsToInsertDoc =
                    q.refs().stream()
                            .map(r -> availableMaterials.get(r.materialKey()))
                            .anyMatch(info -> info != null && info.hasInserts());
            if (!pointsToInsertDoc) {
                violations.add("V-05");
            }
        }
    }

    private static void validateRefs(
            List<SealRef> refs,
            Map<String, MaterialInfo> availableMaterials,
            Set<String> violations) {
        for (SealRef ref : refs) {
            MaterialInfo target = availableMaterials.get(ref.materialKey());
            if (target == null) {
                violations.add("V-05");
                continue;
            }
            if (ref.anchor() != null) {
                if (!"CHAT".equals(target.materialType())
                        || !target.chatAnchors().contains(ref.anchor())) {
                    violations.add("V-05");
                }
            }
        }
    }

    static boolean isConversationSpeaker(String speaker) {
        return speaker != null && (speaker.startsWith("M-") || speaker.startsWith("W-"));
    }

    private static boolean allOptionsHaveSpeaker(List<RawOption> options) {
        return options.stream().allMatch(o -> !isBlank(o.speaker()));
    }

    private static boolean isValidAudio(UUID mediaId, Map<UUID, MediaDescriptor> media) {
        if (mediaId == null) {
            return false;
        }
        MediaDescriptor d = media.get(mediaId);
        return d != null
                && "AUDIO".equals(d.mediaType())
                && "READY".equals(d.status())
                && d.fileSizeBytes() > 0
                && d.fileSizeBytes() <= MAX_AUDIO_BYTES;
    }

    private static boolean isValidImage(UUID mediaId, Map<UUID, MediaDescriptor> media) {
        if (mediaId == null) {
            return false;
        }
        MediaDescriptor d = media.get(mediaId);
        return d != null && "IMAGE".equals(d.mediaType()) && "READY".equals(d.status());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private boolean isPart7ReadingDocument(RawMaterial m) {
        if ("RICH_TEXT".equals(m.materialType())
                || "TABLE".equals(m.materialType())
                || "CHAT".equals(m.materialType())) {
            return true;
        }
        if (!"IMAGE".equals(m.materialType())) {
            return false;
        }
        JsonNode body = parseJson(m.bodyJson());
        String role = body != null ? body.path("document_role").asText("") : "";
        if ("READING_DOCUMENT".equals(role)) {
            return true;
        }
        if ("ILLUSTRATION".equals(role)) {
            return false;
        }
        // Tương thích ngược: tài liệu ảnh đặt khóa doc* nhưng chưa khai document_role vẫn tính là
        // tài liệu đọc.
        return m.materialKey() != null && m.materialKey().startsWith("doc");
    }

    private JsonNode parseJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static UnitValidationKey unitKey(RawUnit unit, Map<UUID, MediaDescriptor> media) {
        List<MediaDescriptor> descriptors = new ArrayList<>();
        if (unit.group() != null) {
            collectMedia(unit.group().materials(), media, descriptors);
        }
        for (RawQuestion q : unit.questions()) {
            collectMedia(q.materials(), media, descriptors);
        }
        return new UnitValidationKey(
                unit,
                descriptors.isEmpty() ? List.of() : Collections.unmodifiableList(descriptors));
    }

    private static void collectMedia(
            List<RawMaterial> materials,
            Map<UUID, MediaDescriptor> media,
            List<MediaDescriptor> out) {
        for (RawMaterial m : materials) {
            if (m.mediaAssetId() != null) {
                out.add(media.get(m.mediaAssetId()));
            }
        }
    }

    private record UnitValidationKey(RawUnit unit, List<MediaDescriptor> mediaDescriptors) {}

    private record MaterialInfo(String materialType, Set<String> chatAnchors, boolean hasInserts) {}
}
