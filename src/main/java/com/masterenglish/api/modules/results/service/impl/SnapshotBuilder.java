package com.masterenglish.api.modules.results.service.impl;

import com.masterenglish.api.common.events.PracticeEvents.SealGroup;
import com.masterenglish.api.common.events.PracticeEvents.SealMaterial;
import com.masterenglish.api.common.events.PracticeEvents.SealOption;
import com.masterenglish.api.common.events.PracticeEvents.SealQuestion;
import com.masterenglish.api.common.events.PracticeEvents.SealRef;
import com.masterenglish.api.common.events.PracticeEvents.SealSource;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.GroupResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.MaterialResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.OptionResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.QuestionResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.SavedAnswerResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.SourceResponse;
import com.masterenglish.api.modules.results.dto.response.RefResponse;
import com.masterenglish.api.modules.results.repository.fragment.AttemptSnapshotWriteOperations.GroupSnapshotRow;
import com.masterenglish.api.modules.results.repository.fragment.AttemptSnapshotWriteOperations.NewAttemptRow;
import com.masterenglish.api.modules.results.repository.fragment.AttemptSnapshotWriteOperations.OptionRow;
import com.masterenglish.api.modules.results.repository.fragment.AttemptSnapshotWriteOperations.QuestionSnapshotRow;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Pure snapshot builder mapping {@link SealSource} into DB write rows and active DTOs (02 §6). */
final class SnapshotBuilder {

    static final int TEMPLATE_CACHE_MAX_ENTRIES = 1024;

    private static final BoundedTemplateCache<GroupTemplateKey, GroupTemplate>
            GROUP_TEMPLATE_CACHE = new BoundedTemplateCache<>(TEMPLATE_CACHE_MAX_ENTRIES);
    private static final BoundedTemplateCache<QuestionTemplateKey, QuestionTemplate>
            QUESTION_TEMPLATE_CACHE = new BoundedTemplateCache<>(TEMPLATE_CACHE_MAX_ENTRIES);

    record BuiltSnapshot(
            NewAttemptRow attemptRow,
            List<UUID> sourceTopicIds,
            List<GroupSnapshotRow> groupRows,
            List<QuestionSnapshotRow> questionRows,
            List<OptionRow> optionRows,
            Set<UUID> mediaAssetIds,
            ActiveAttemptResponse activeResponse) {}

    private SnapshotBuilder() {}

    static BuiltSnapshot build(
            UUID attemptId,
            UUID requestId,
            UUID userId,
            Instant now,
            String attemptMode,
            String requestHash,
            String sourceType,
            UUID singleTopicId,
            List<UUID> requestedTopicIds,
            SealSource seal,
            JsonMapper jsonMapper) {
        List<UUID> sortedMixedTopics =
                "MIXED_GRAMMAR".equals(sourceType) && requestedTopicIds != null
                        ? requestedTopicIds.stream()
                                .distinct()
                                .sorted(Comparator.comparing(UUID::toString))
                                .toList()
                        : List.of();
        List<UUID> responseTopics =
                switch (sourceType) {
                    case "GRAMMAR_TOPIC" -> List.of(singleTopicId);
                    case "MIXED_GRAMMAR" -> sortedMixedTopics;
                    default -> List.of();
                };

        String sourceConfigJson =
                buildSourceConfig(
                        seal.category(),
                        attemptMode,
                        seal.questions().size(),
                        seal.practiceSetId(),
                        responseTopics,
                        jsonMapper);

        NewAttemptRow attemptRow =
                new NewAttemptRow(
                        attemptId,
                        userId,
                        seal.category(),
                        sourceType,
                        singleTopicId,
                        seal.practiceSetId(),
                        seal.sourceRevisionId(),
                        sourceConfigJson,
                        requestId,
                        requestHash,
                        seal.questions().size(),
                        attemptMode,
                        now);

        String mediaPrefix = mediaUrlPrefix(attemptId);
        Set<UUID> mediaAssetIds = new LinkedHashSet<>();
        Map<UUID, UUID> groupSnapshotIdBySource = HashMap.newHashMap(seal.groups().size());
        List<GroupSnapshotRow> groupRows = new ArrayList<>(seal.groups().size());
        List<GroupResponse> groupResponses = new ArrayList<>(seal.groups().size());

        for (SealGroup group : seal.groups()) {
            UUID groupSnapshotId = UUID.randomUUID();
            groupSnapshotIdBySource.put(group.groupId(), groupSnapshotId);

            GroupTemplate template =
                    GROUP_TEMPLATE_CACHE.getOrCompute(
                            new GroupTemplateKey(
                                    group.partNumber(),
                                    group.groupType(),
                                    group.title(),
                                    group.speakerCount(),
                                    group.materials()),
                            key -> buildGroupTemplate(group, jsonMapper));

            mediaAssetIds.addAll(template.mediaAssetIds());

            groupRows.add(
                    new GroupSnapshotRow(
                            groupSnapshotId,
                            group.groupId(),
                            group.sourceRevisionId(),
                            group.ordinal(),
                            group.partNumber(),
                            group.expectedQuestionCount(),
                            template.publicJson(),
                            template.privateJson()));

            List<MaterialResponse> matDtos =
                    toMaterialResponses(
                            mediaPrefix,
                            template.publicMaterials(),
                            template.publicBodies(),
                            jsonMapper);
            groupResponses.add(
                    new GroupResponse(
                            groupSnapshotId,
                            group.ordinal(),
                            group.partNumber(),
                            group.groupType(),
                            group.title(),
                            group.speakerCount(),
                            matDtos));
        }

        List<QuestionSnapshotRow> questionRows = new ArrayList<>(seal.questions().size());
        List<OptionRow> optionRows = new ArrayList<>(seal.questions().size() * 4);
        List<QuestionResponse> questionResponses = new ArrayList<>(seal.questions().size());
        Map<UUID, SavedAnswerResponse> savedAnswers =
                LinkedHashMap.newLinkedHashMap(seal.questions().size());

        for (SealQuestion q : seal.questions()) {
            UUID snapshotId = UUID.randomUUID();
            UUID groupSnapshotId =
                    q.groupId() == null ? null : groupSnapshotIdBySource.get(q.groupId());

            QuestionTemplate template =
                    QUESTION_TEMPLATE_CACHE.getOrCompute(
                            new QuestionTemplateKey(
                                    q.category(),
                                    q.partNumber(),
                                    q.questionTypeCode(),
                                    q.practiceMode(),
                                    q.optionOrder(),
                                    q.optionDisplay(),
                                    q.questionKind(),
                                    q.blankKey(),
                                    q.prompt(),
                                    q.insertSentence(),
                                    q.refs(),
                                    q.materials(),
                                    q.topicIds(),
                                    q.wordSenseIds()),
                            key -> buildQuestionTemplate(q, jsonMapper));

            mediaAssetIds.addAll(template.mediaAssetIds());

            List<SealOption> orderedOptions = orderOptions(requestId, q);
            List<OptionResponse> optionDtos = new ArrayList<>(orderedOptions.size());
            boolean labelOnly = "LABEL_ONLY".equals(q.optionDisplay());
            ArrayNode optionTranscripts = labelOnly ? jsonMapper.createArrayNode() : null;
            UUID correctOptionSnapshotId = null;
            Integer correctOrdinal = null;

            for (int i = 0; i < orderedOptions.size(); i++) {
                SealOption srcOpt = orderedOptions.get(i);
                int position = i + 1;
                String label = String.valueOf((char) ('A' + i));
                UUID optionSnapshotId = UUID.randomUUID();

                if (srcOpt.sourceOptionId().equals(q.correctSourceOptionId())) {
                    correctOptionSnapshotId = optionSnapshotId;
                    correctOrdinal = position;
                }

                String storedBody = labelOnly ? null : srcOpt.body();
                optionRows.add(
                        new OptionRow(
                                optionSnapshotId,
                                q.displayNumber(),
                                position,
                                storedBody,
                                snapshotId,
                                srcOpt.sourceOptionId()));
                optionDtos.add(new OptionResponse(optionSnapshotId, label, storedBody));

                if (labelOnly) {
                    ObjectNode tr = jsonMapper.createObjectNode();
                    tr.put("ordinal", position);
                    tr.put("label", label);
                    tr.put("speaker", srcOpt.speaker());
                    tr.put("text", srcOpt.body());
                    optionTranscripts.add(tr);
                }
            }

            if (correctOptionSnapshotId == null) {
                throw new IllegalStateException(
                        "Missing correct option in sealed question " + q.questionId());
            }

            String keyJson =
                    buildAnswerKeyJson(
                            q,
                            correctOptionSnapshotId,
                            correctOrdinal,
                            optionTranscripts,
                            jsonMapper);

            UUID attributedTopicId =
                    "GRAMMAR".equals(q.category()) ? resolveGrammarTopicId(q) : null;

            questionRows.add(
                    new QuestionSnapshotRow(
                            q.displayNumber(),
                            snapshotId,
                            q.questionId(),
                            attributedTopicId,
                            q.practiceMode(),
                            groupSnapshotId,
                            q.sourceRevisionId(),
                            q.category(),
                            q.partNumber(),
                            q.optionOrder(),
                            template.questionJson(),
                            keyJson));

            List<MaterialResponse> qMatDtos =
                    toMaterialResponses(
                            mediaPrefix,
                            template.publicMaterials(),
                            template.publicBodies(),
                            jsonMapper);

            questionResponses.add(
                    new QuestionResponse(
                            snapshotId,
                            q.displayNumber(),
                            q.displayNumber(),
                            groupSnapshotId,
                            q.partNumber(),
                            q.questionKind(),
                            q.optionDisplay(),
                            q.prompt(),
                            q.blankKey(),
                            q.insertSentence(),
                            template.refDtos(),
                            qMatDtos,
                            optionDtos));
            savedAnswers.put(snapshotId, new SavedAnswerResponse(null, 0));
        }

        ActiveAttemptResponse activeResponse =
                new ActiveAttemptResponse(
                        attemptId,
                        seal.category(),
                        attemptMode,
                        "IN_PROGRESS",
                        new SourceResponse(sourceType, seal.practiceSetId(), responseTopics),
                        seal.questions().size(),
                        now,
                        now,
                        null,
                        groupResponses,
                        questionResponses,
                        savedAnswers);

        return new BuiltSnapshot(
                attemptRow,
                sortedMixedTopics,
                groupRows,
                questionRows,
                optionRows,
                mediaAssetIds,
                activeResponse);
    }

    private static UUID resolveGrammarTopicId(SealQuestion q) {
        if (q.attributedTopicId() != null) {
            return q.attributedTopicId();
        }
        return q.topicIds().stream()
                .min(Comparator.comparing(UUID::toString))
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "GRAMMAR question missing topic_id: " + q.questionId()));
    }

    private static GroupTemplate buildGroupTemplate(SealGroup group, JsonMapper jsonMapper) {
        List<SealMaterial> publicMaterials = new ArrayList<>();
        List<SealMaterial> privateMaterials = new ArrayList<>();
        List<UUID> mediaIds = new ArrayList<>();
        for (SealMaterial m : group.materials()) {
            if (m.mediaAssetId() != null) {
                mediaIds.add(m.mediaAssetId());
            }
            if ("AFTER_SUBMIT".equals(m.visibility())) {
                privateMaterials.add(m);
            } else {
                publicMaterials.add(m);
            }
        }
        List<JsonNode> publicBodies = parseMaterialBodies(publicMaterials, jsonMapper);
        String publicJson = buildGroupPublicJson(group, publicMaterials, publicBodies, jsonMapper);
        String privateJson = buildGroupPrivateJson(privateMaterials, jsonMapper);
        return new GroupTemplate(
                List.copyOf(publicMaterials),
                List.copyOf(publicBodies),
                List.copyOf(mediaIds),
                publicJson,
                privateJson);
    }

    private static QuestionTemplate buildQuestionTemplate(SealQuestion q, JsonMapper jsonMapper) {
        // Schema v1 has no private slot for question materials, so only BEFORE_SUBMIT ones are
        // sealed.
        List<SealMaterial> publicMaterials =
                q.materials().stream().filter(m -> "BEFORE_SUBMIT".equals(m.visibility())).toList();
        List<UUID> mediaIds = new ArrayList<>();
        for (SealMaterial m : publicMaterials) {
            if (m.mediaAssetId() != null) {
                mediaIds.add(m.mediaAssetId());
            }
        }
        List<JsonNode> publicBodies = parseMaterialBodies(publicMaterials, jsonMapper);
        String questionJson = buildQuestionJson(q, publicMaterials, publicBodies, jsonMapper);
        List<RefResponse> refDtos =
                q.refs().isEmpty()
                        ? List.of()
                        : q.refs().stream()
                                .map(r -> new RefResponse(r.materialKey(), r.anchor()))
                                .toList();
        return new QuestionTemplate(
                publicMaterials,
                List.copyOf(publicBodies),
                List.copyOf(mediaIds),
                refDtos,
                questionJson);
    }

    private static List<SealOption> orderOptions(UUID requestId, SealQuestion q) {
        if (!"SHUFFLED".equals(q.optionOrder())) {
            if (optionsSorted(q.options())) {
                return q.options();
            }
            return q.options().stream()
                    .sorted(Comparator.comparingInt(SealOption::position))
                    .toList();
        }
        return q.options().stream()
                .sorted(
                        Comparator.comparing(
                                        (SealOption opt) ->
                                                shuffleKey(
                                                        requestId,
                                                        q.questionId(),
                                                        opt.sourceOptionId()))
                                .thenComparing(opt -> opt.sourceOptionId().toString()))
                .toList();
    }

    private static String shuffleKey(UUID requestId, UUID questionId, UUID sourceOptionId) {
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(
                                    (requestId.toString()
                                                    + questionId.toString()
                                                    + sourceOptionId.toString())
                                            .getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }

    private static String buildSourceConfig(
            String category,
            String mode,
            int questionCount,
            UUID practiceSetId,
            List<UUID> topicIds,
            JsonMapper mapper) {
        ObjectNode node = mapper.createObjectNode();
        node.put("category", category);
        node.put("mode", mode);
        node.put("questionCount", questionCount);
        if (practiceSetId != null) {
            node.put("practiceSetId", practiceSetId.toString());
        }
        if (!topicIds.isEmpty()) {
            ArrayNode arr = node.putArray("topicIds");
            topicIds.forEach(id -> arr.add(id.toString()));
        }
        return writeJson(mapper, node);
    }

    private static String buildGroupPublicJson(
            SealGroup group,
            List<SealMaterial> publicMaterials,
            List<JsonNode> publicBodies,
            JsonMapper mapper) {
        ObjectNode node = mapper.createObjectNode();
        node.put("schema_version", 1);
        node.put("category", "TOEIC");
        node.put("part_number", group.partNumber());
        node.put("group_type", group.groupType());
        if (group.title() != null) {
            node.put("title", group.title());
        }
        if (group.speakerCount() != null) {
            node.put("speaker_count", group.speakerCount());
        }
        node.set("materials", toMaterialNodes(publicMaterials, publicBodies, mapper));
        return writeJson(mapper, node);
    }

    private static String buildGroupPrivateJson(
            List<SealMaterial> privateMaterials, JsonMapper mapper) {
        if (privateMaterials.isEmpty()) {
            return null;
        }
        ObjectNode node = mapper.createObjectNode();
        node.put("schema_version", 1);
        node.set(
                "materials",
                toMaterialNodes(
                        privateMaterials, parseMaterialBodies(privateMaterials, mapper), mapper));
        return writeJson(mapper, node);
    }

    private static String buildQuestionJson(
            SealQuestion q,
            List<SealMaterial> publicMaterials,
            List<JsonNode> publicBodies,
            JsonMapper mapper) {
        ObjectNode node = mapper.createObjectNode();
        node.put("schema_version", 1);
        node.put("category", q.category());
        if (q.partNumber() != null) {
            node.put("part_number", q.partNumber());
        } else {
            node.putNull("part_number");
        }
        node.put("question_type_code", q.questionTypeCode());
        node.put("practice_mode", q.practiceMode());
        node.put("option_order", q.optionOrder());
        node.put("option_display", q.optionDisplay());
        node.put("question_kind", q.questionKind());
        if (q.blankKey() != null) {
            node.put("blank_key", q.blankKey());
        }
        if (q.prompt() != null) {
            node.put("prompt", q.prompt());
        } else {
            node.putNull("prompt");
        }
        if (q.insertSentence() != null) {
            node.put("insert_sentence", q.insertSentence());
        }
        node.set("refs", toRefNodes(q.refs(), mapper));
        node.set("materials", toMaterialNodes(publicMaterials, publicBodies, mapper));

        ObjectNode meta = node.putObject("meta");
        ArrayNode topicArr = meta.putArray("topic_ids");
        q.topicIds().stream().map(UUID::toString).sorted().forEach(topicArr::add);
        ArrayNode senseArr = meta.putArray("word_sense_ids");
        q.wordSenseIds().stream().map(UUID::toString).sorted().forEach(senseArr::add);
        return writeJson(mapper, node);
    }

    private static String buildAnswerKeyJson(
            SealQuestion q,
            UUID correctOptionSnapshotId,
            int correctOrdinal,
            ArrayNode optionTranscripts,
            JsonMapper mapper) {
        ObjectNode node = mapper.createObjectNode();
        node.put("schema_version", 1);
        node.put("correct_option_snapshot_id", correctOptionSnapshotId.toString());
        node.put("correct_option_ordinal", correctOrdinal);
        node.put("explanation", q.explanation());
        node.set("evidence", toRefNodes(q.evidence(), mapper));
        if (optionTranscripts != null) {
            node.set("option_transcripts", optionTranscripts);
        }
        if (q.promptTranscript() != null) {
            ObjectNode pt = node.putObject("prompt_transcript");
            pt.put("speaker", q.promptTranscript().speaker());
            pt.put("text", q.promptTranscript().text());
        }
        return writeJson(mapper, node);
    }

    private static ArrayNode toRefNodes(List<SealRef> refs, JsonMapper mapper) {
        ArrayNode arr = mapper.createArrayNode();
        for (SealRef ref : refs) {
            ObjectNode r = mapper.createObjectNode();
            r.put("material_key", ref.materialKey());
            if (ref.anchor() != null) {
                r.put("anchor", ref.anchor());
            }
            arr.add(r);
        }
        return arr;
    }

    private static List<JsonNode> parseMaterialBodies(
            List<SealMaterial> materials, JsonMapper mapper) {
        if (materials.isEmpty()) {
            return List.of();
        }
        List<JsonNode> bodies = new ArrayList<>(materials.size());
        for (SealMaterial m : materials) {
            bodies.add(readTree(mapper, m.bodyJson()));
        }
        return bodies;
    }

    private static ArrayNode toMaterialNodes(
            List<SealMaterial> materials, List<JsonNode> bodies, JsonMapper mapper) {
        ArrayNode arr = mapper.createArrayNode();
        for (int i = 0; i < materials.size(); i++) {
            SealMaterial m = materials.get(i);
            ObjectNode node = mapper.createObjectNode();
            node.put("material_key", m.materialKey());
            node.put("material_type", m.materialType());
            node.put("visibility", m.visibility());
            node.put("position", m.position());
            if (m.mediaAssetId() != null) {
                node.put("media_asset_id", m.mediaAssetId().toString());
            }
            node.set("body", bodies.get(i));
            arr.add(node);
        }
        return arr;
    }

    private static List<MaterialResponse> toMaterialResponses(
            String mediaPrefix,
            List<SealMaterial> materials,
            List<JsonNode> bodies,
            JsonMapper mapper) {
        if (materials.isEmpty()) {
            return List.of();
        }
        List<MaterialResponse> out = new ArrayList<>(materials.size());
        for (int i = 0; i < materials.size(); i++) {
            SealMaterial m = materials.get(i);
            String mediaUrl = m.mediaAssetId() != null ? mediaPrefix + m.mediaAssetId() : null;
            out.add(
                    new MaterialResponse(
                            m.materialKey(),
                            m.materialType(),
                            m.position(),
                            mediaUrl,
                            ActiveAttemptMapper.toBody(mapper, bodies.get(i))));
        }
        return out;
    }

    private static boolean optionsSorted(List<SealOption> options) {
        for (int i = 1; i < options.size(); i++) {
            if (options.get(i - 1).position() > options.get(i).position()) {
                return false;
            }
        }
        return true;
    }

    static String mediaUrlPrefix(UUID attemptId) {
        return "/api/v1/attempts/" + attemptId + "/media/";
    }

    private static JsonNode readTree(JsonMapper mapper, String json) {
        try {
            return json == null ? mapper.createObjectNode() : mapper.readTree(json);
        } catch (JacksonException e) {
            throw new IllegalStateException("Malformed material JSON", e);
        }
    }

    private static String writeJson(JsonMapper mapper, ObjectNode node) {
        try {
            return mapper.writeValueAsString(node);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize snapshot JSON", e);
        }
    }

    private record GroupTemplateKey(
            Integer partNumber,
            String groupType,
            String title,
            Integer speakerCount,
            List<SealMaterial> materials) {}

    private record GroupTemplate(
            List<SealMaterial> publicMaterials,
            List<JsonNode> publicBodies,
            List<UUID> mediaAssetIds,
            String publicJson,
            String privateJson) {}

    private record QuestionTemplateKey(
            String category,
            Integer partNumber,
            String questionTypeCode,
            String practiceMode,
            String optionOrder,
            String optionDisplay,
            String questionKind,
            String blankKey,
            String prompt,
            String insertSentence,
            List<SealRef> refs,
            List<SealMaterial> materials,
            Set<UUID> topicIds,
            Set<UUID> wordSenseIds) {}

    private record QuestionTemplate(
            List<SealMaterial> publicMaterials,
            List<JsonNode> publicBodies,
            List<UUID> mediaAssetIds,
            List<RefResponse> refDtos,
            String questionJson) {}

    private static final class BoundedTemplateCache<K, V> {
        private final int maxEntries;
        private final ConcurrentHashMap<K, V> map;
        private final ArrayDeque<K> order;

        BoundedTemplateCache(int maxEntries) {
            this.maxEntries = maxEntries;
            this.map = new ConcurrentHashMap<>(Math.min(maxEntries, 256));
            this.order = new ArrayDeque<>(Math.min(maxEntries, 256));
        }

        V getOrCompute(K key, Function<K, V> loader) {
            Objects.requireNonNull(key, "key must not be null");
            V cached = map.get(key);
            if (cached != null) {
                return cached;
            }
            V computed =
                    Objects.requireNonNull(loader.apply(key), "computed value must not be null");
            synchronized (order) {
                V existing = map.putIfAbsent(key, computed);
                if (existing != null) {
                    return existing;
                }
                order.addLast(key);
                while (order.size() > maxEntries) {
                    K evicted = order.removeFirst();
                    map.remove(evicted);
                }
                return computed;
            }
        }
    }
}
