package com.masterenglish.api.modules.practice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Read model of the published QUESTION revision. Replaced whenever a new revision is published. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "questions")
public class Question {

    @Id private UUID id;

    @Column(name = "published_revision_id", nullable = false)
    private UUID publishedRevisionId;

    @Column(nullable = false, length = 16)
    private String category;

    @Column(name = "part_number")
    private Short partNumber;

    @Column(name = "group_id")
    private UUID groupId;

    @Column(name = "group_position")
    private Short groupPosition;

    @Column(name = "blank_key", length = 8)
    private String blankKey;

    @Column(name = "option_order", nullable = false, length = 8)
    private String optionOrder;

    @Column(name = "question_kind", length = 24)
    private String questionKind;

    @Column(name = "insert_sentence")
    private String insertSentence;

    @Column(name = "prompt_speaker", length = 8)
    private String promptSpeaker;

    @Column(name = "prompt_transcript")
    private String promptTranscript;

    @Column(name = "question_type_code", nullable = false, length = 32)
    private String questionTypeCode;

    @Column(name = "practice_mode", nullable = false, length = 32)
    private String practiceMode;

    @Column(nullable = false, length = 8)
    private String difficulty;

    @Column private String prompt;

    @Column(nullable = false)
    private String explanation;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String refs;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String evidence;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Question(
            UUID id,
            UUID publishedRevisionId,
            String questionTypeCode,
            String practiceMode,
            String difficulty,
            String prompt,
            String explanation,
            Instant now) {
        this(
                id,
                publishedRevisionId,
                "GRAMMAR",
                null,
                null,
                null,
                null,
                "FIXED",
                null,
                null,
                null,
                null,
                questionTypeCode,
                practiceMode,
                difficulty,
                prompt,
                explanation,
                "[]",
                "[]",
                now);
    }

    public Question(
            UUID id,
            UUID publishedRevisionId,
            String category,
            Short partNumber,
            UUID groupId,
            Short groupPosition,
            String blankKey,
            String optionOrder,
            String questionKind,
            String insertSentence,
            String promptSpeaker,
            String promptTranscript,
            String questionTypeCode,
            String practiceMode,
            String difficulty,
            String prompt,
            String explanation,
            String refs,
            String evidence,
            Instant now) {
        this.id = id;
        this.publishedRevisionId = publishedRevisionId;
        this.category = category;
        this.partNumber = partNumber;
        this.groupId = groupId;
        this.groupPosition = groupPosition;
        this.blankKey = blankKey;
        this.optionOrder = optionOrder;
        this.questionKind = questionKind;
        this.insertSentence = insertSentence;
        this.promptSpeaker = promptSpeaker;
        this.promptTranscript = promptTranscript;
        this.questionTypeCode = questionTypeCode;
        this.practiceMode = practiceMode;
        this.difficulty = difficulty;
        this.prompt = prompt;
        this.explanation = explanation;
        this.refs = refs;
        this.evidence = evidence;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void replaceWith(
            UUID revisionId,
            String questionTypeCode,
            String practiceMode,
            String difficulty,
            String prompt,
            String explanation,
            Instant now) {
        replaceWith(
                revisionId,
                "GRAMMAR",
                null,
                null,
                null,
                null,
                "FIXED",
                null,
                null,
                null,
                null,
                questionTypeCode,
                practiceMode,
                difficulty,
                prompt,
                explanation,
                "[]",
                "[]",
                now);
    }

    public void replaceWith(
            UUID revisionId,
            String category,
            Short partNumber,
            UUID groupId,
            Short groupPosition,
            String blankKey,
            String optionOrder,
            String questionKind,
            String insertSentence,
            String promptSpeaker,
            String promptTranscript,
            String questionTypeCode,
            String practiceMode,
            String difficulty,
            String prompt,
            String explanation,
            String refs,
            String evidence,
            Instant now) {
        this.publishedRevisionId = revisionId;
        this.category = category;
        this.partNumber = partNumber;
        this.groupId = groupId;
        this.groupPosition = groupPosition;
        this.blankKey = blankKey;
        this.optionOrder = optionOrder;
        this.questionKind = questionKind;
        this.insertSentence = insertSentence;
        this.promptSpeaker = promptSpeaker;
        this.promptTranscript = promptTranscript;
        this.questionTypeCode = questionTypeCode;
        this.practiceMode = practiceMode;
        this.difficulty = difficulty;
        this.prompt = prompt;
        this.explanation = explanation;
        this.refs = refs;
        this.evidence = evidence;
        this.updatedAt = now;
    }
}
