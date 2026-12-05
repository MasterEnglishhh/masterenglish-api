package com.masterenglish.api.modules.vocabulary.repository;

import com.masterenglish.api.modules.vocabulary.entity.VocabGameSessionItem;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VocabGameSessionItemRepository extends JpaRepository<VocabGameSessionItem, UUID> {}
