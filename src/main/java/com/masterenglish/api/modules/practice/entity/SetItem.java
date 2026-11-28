package com.masterenglish.api.modules.practice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Ordered member unit (standalone question or question group) in a FIXED practice set. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "set_items")
public class SetItem {

    @Id private UUID id;

    @Column(name = "set_id", nullable = false)
    private UUID setId;

    @Column(nullable = false)
    private int position;

    @Column(name = "question_id")
    private UUID questionId;

    @Column(name = "group_id")
    private UUID groupId;

    public SetItem(UUID id, UUID setId, int position, UUID questionId, UUID groupId) {
        this.id = id;
        this.setId = setId;
        this.position = position;
        this.questionId = questionId;
        this.groupId = groupId;
    }
}
