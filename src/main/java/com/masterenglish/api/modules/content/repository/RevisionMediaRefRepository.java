package com.masterenglish.api.modules.content.repository;

import com.masterenglish.api.modules.content.entity.RevisionMediaRef;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface RevisionMediaRefRepository
        extends JpaRepository<RevisionMediaRef, RevisionMediaRef.RevisionMediaRefId> {}
