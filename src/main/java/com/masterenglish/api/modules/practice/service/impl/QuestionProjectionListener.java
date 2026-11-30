package com.masterenglish.api.modules.practice.service.impl;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.GroupedQuestionCheckRequested;
import com.masterenglish.api.common.events.ContentEvents.RevisionPublished;
import com.masterenglish.api.modules.practice.entity.Question;
import com.masterenglish.api.modules.practice.entity.QuestionMaterial;
import com.masterenglish.api.modules.practice.entity.QuestionOption;
import com.masterenglish.api.modules.practice.entity.QuestionTopic;
import com.masterenglish.api.modules.practice.entity.QuestionWord;
import com.masterenglish.api.modules.practice.repository.QuestionMaterialRepository;
import com.masterenglish.api.modules.practice.repository.QuestionOptionRepository;
import com.masterenglish.api.modules.practice.repository.QuestionRepository;
import com.masterenglish.api.modules.practice.repository.QuestionTopicRepository;
import com.masterenglish.api.modules.practice.repository.QuestionWordRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Copies a published QUESTION revision into the practice read model, inside the publication. */
@Component
public class QuestionProjectionListener {

    private static final String QUESTION = QuestionSnapshotValidator.QUESTION;

    private final QuestionRepository questions;
    private final QuestionOptionRepository questionOptions;
    private final QuestionMaterialRepository questionMaterials;
    private final QuestionTopicRepository questionTopics;
    private final QuestionWordRepository questionWords;
    private final ObjectMapper mapper;
    private final ContentEvents contentEvents;
    private final Clock clock;

    public QuestionProjectionListener(
            QuestionRepository questions,
            QuestionOptionRepository questionOptions,
            QuestionMaterialRepository questionMaterials,
            QuestionTopicRepository questionTopics,
            QuestionWordRepository questionWords,
            ObjectMapper mapper,
            ContentEvents contentEvents,
            Clock clock) {
        this.questions = questions;
        this.questionOptions = questionOptions;
        this.questionMaterials = questionMaterials;
        this.questionTopics = questionTopics;
        this.questionWords = questionWords;
        this.mapper = mapper;
        this.contentEvents = contentEvents;
        this.clock = clock;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void on(GroupedQuestionCheckRequested event) {
        boolean grouped =
                questions
                        .findByIdForUpdate(event.questionId())
                        .map(Question::isGrouped)
                        .orElse(false);
        event.reply().complete(grouped);
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void on(RevisionPublished event) {
        if (!QUESTION.equals(event.type())) {
            return;
        }
        JsonNode root = root(event.snapshot());
        JsonNode data = root.has("data") ? root.path("data") : root;
        UUID id = event.itemId();
        UUID revisionId = event.revisionId();
        String category = data.hasNonNull("category") ? data.path("category").asText() : "GRAMMAR";
        Integer partNumber =
                data.hasNonNull("part_number") ? data.path("part_number").asInt() : null;
        Optional<Question> existing = questions.findById(id);
        GroupRef ref = groupRef(data, existing);
        UUID groupId = ref.groupId();
        Integer groupPosition = ref.groupPosition();
        String blankKey = ref.blankKey();
        String optionOrder =
                data.hasNonNull("option_order") ? data.path("option_order").asText() : "FIXED";
        String rawQuestionKind = nullableText(data, "question_kind");
        String questionKind =
                ("TOEIC".equals(category) && rawQuestionKind == null)
                        ? "STANDARD"
                        : rawQuestionKind;
        String insertSentence = nullableText(data, "insert_sentence");

        JsonNode ptNode = data.get("prompt_transcript");
        String promptSpeaker =
                ptNode != null && ptNode.isObject() ? nullableText(ptNode, "speaker") : null;
        String promptTranscript =
                ptNode != null && ptNode.isObject() ? nullableText(ptNode, "text") : null;
        String type = data.path("question_type_code").asText();
        String mode = data.path("practice_mode").asText();
        String difficulty = data.path("difficulty").asText();
        String prompt = nullableText(data, "prompt");
        String explanation = data.path("explanation").asText();
        String refs =
                data.has("refs") && data.get("refs").isArray() ? data.get("refs").toString() : "[]";
        String evidence =
                data.has("evidence") && data.get("evidence").isArray()
                        ? data.get("evidence").toString()
                        : "[]";

        UUID correctOptionId =
                UUID.fromString(data.path("answer_key").path("correctOptionId").asText());
        var now = clock.instant();

        existing
                .ifPresentOrElse(
                        q ->
                                q.replaceWith(
                                        revisionId,
                                        category,
                                        partNumber,
                                        groupId,
                                        groupPosition,
                                        blankKey,
                                        optionOrder,
                                        questionKind,
                                        insertSentence,
                                        promptSpeaker,
                                        promptTranscript,
                                        type,
                                        mode,
                                        difficulty,
                                        prompt,
                                        explanation,
                                        refs,
                                        evidence,
                                        now),
                        () ->
                                questions.save(
                                        new Question(
                                                id,
                                                revisionId,
                                                category,
                                                partNumber,
                                                groupId,
                                                groupPosition,
                                                blankKey,
                                                optionOrder,
                                                questionKind,
                                                insertSentence,
                                                promptSpeaker,
                                                promptTranscript,
                                                type,
                                                mode,
                                                difficulty,
                                                prompt,
                                                explanation,
                                                refs,
                                                evidence,
                                                now)));

        questionOptions.deleteByQuestionId(id);
        questionOptions.flush();
        List<QuestionOption> options = new ArrayList<>();
        for (JsonNode option : data.path("options")) {
            UUID optionId = UUID.fromString(option.path("id").asText());
            String speaker = nullableText(option, "speaker");
            options.add(
                    new QuestionOption(
                            optionId,
                            id,
                            option.path("position").asInt(),
                            option.path("body").asText(),
                            optionId.equals(correctOptionId),
                            speaker));
        }
        questionOptions.saveAll(options);

        questionMaterials.deleteByQuestionId(id);
        questionMaterials.flush();
        List<QuestionMaterial> mats = new ArrayList<>();
        for (JsonNode m :
                AuthoringContentAdapter.materials(data.path("materials"), contentEvents::describeMedia)) {
            String key = m.path("material_key").asText();
            String matType = m.path("material_type").asText();
            String visibility = m.path("visibility").asText();
            String usageRole =
                    "TRANSCRIPT".equals(matType)
                            ? "TRANSCRIPT"
                            : ("AFTER_SUBMIT".equals(visibility) ? "EXPLANATION" : "STIMULUS");
            UUID mediaId =
                    m.hasNonNull("media_asset_id")
                            ? UUID.fromString(m.path("media_asset_id").asText())
                            : null;
            mats.add(
                    new QuestionMaterial(
                            UUID.nameUUIDFromBytes((id + ":qmat:" + key).getBytes(UTF_8)),
                            id,
                            (short) m.path("position").asInt(),
                            key,
                            matType,
                            usageRole,
                            mediaId,
                            m.path("body").toString()));
        }
        questionMaterials.saveAll(mats);

        questionTopics.deleteByIdQuestionId(id);
        questionTopics.flush();
        if (data.hasNonNull("topic_ids") && data.path("topic_ids").isArray()) {
            List<QuestionTopic> topics = new ArrayList<>();
            for (JsonNode topic : data.path("topic_ids")) {
                topics.add(new QuestionTopic(id, UUID.fromString(topic.asText())));
            }
            questionTopics.saveAll(topics);
            questionTopics.flush();
        }

        questionWords.deleteByIdQuestionId(id);
        questionWords.flush();
        if (data.hasNonNull("word_sense_ids") && data.path("word_sense_ids").isArray()) {
            List<QuestionWord> words = new ArrayList<>();
            for (JsonNode ws : data.path("word_sense_ids")) {
                words.add(new QuestionWord(id, UUID.fromString(ws.asText().strip())));
            }
            questionWords.saveAll(words);
            questionWords.flush();
        }
    }

    /**
     * Group membership of a revision. A revision that names no group keeps the membership a group
     * publication already gave the question; only the group's own children list assigns it.
     */
    private static GroupRef groupRef(JsonNode data, Optional<Question> existing) {
        JsonNode groupNode = data.get("group");
        boolean namesGroup = groupNode != null && groupNode.isObject();
        String blankKey = nullableText(data, "blank_key");
        if (!namesGroup && existing.map(Question::isGrouped).orElse(false)) {
            Question member = existing.get();
            return new GroupRef(
                    member.getGroupId(),
                    member.getGroupPosition(),
                    blankKey != null ? blankKey : member.getBlankKey());
        }
        return new GroupRef(
                namesGroup && groupNode.hasNonNull("group_id")
                        ? UUID.fromString(groupNode.path("group_id").asText())
                        : null,
                namesGroup && groupNode.hasNonNull("group_position")
                        ? groupNode.path("group_position").asInt()
                        : null,
                blankKey);
    }

    private record GroupRef(UUID groupId, Integer groupPosition, String blankKey) {}

    private static String nullableText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private JsonNode root(String snapshot) {
        try {
            return mapper.readTree(snapshot);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Published question snapshot is not valid JSON.", ex);
        }
    }
}
