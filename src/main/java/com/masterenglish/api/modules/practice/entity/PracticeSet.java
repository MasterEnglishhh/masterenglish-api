package com.masterenglish.api.modules.practice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Read-only projection entity for published practice sets. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "practice_sets")
public class PracticeSet {

    @Id private UUID id;

    @Column(name = "published_revision_id", nullable = false)
    private UUID publishedRevisionId;

    @Column(nullable = false, length = 16)
    private String category;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(name = "part_number")
    private Short partNumber;

    @Column(length = 8)
    private String difficulty;

    private String description;

    @Column(name = "selection_mode", nullable = false, length = 8)
    private String selectionMode;

    @Column(name = "time_limit_seconds")
    private Integer timeLimitSeconds;
}
