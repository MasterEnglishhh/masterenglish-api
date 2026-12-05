package com.masterenglish.api.modules.vocabulary.repository;

import com.masterenglish.api.modules.vocabulary.entity.TypingSessionItem;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TypingSessionItemRepository extends JpaRepository<TypingSessionItem, UUID> {}
