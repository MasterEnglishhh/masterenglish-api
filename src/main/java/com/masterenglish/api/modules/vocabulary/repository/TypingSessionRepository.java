package com.masterenglish.api.modules.vocabulary.repository;

import com.masterenglish.api.modules.vocabulary.entity.TypingSession;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface TypingSessionRepository extends JpaRepository<TypingSession, UUID> {
    Optional<TypingSession> findByIdAndUserId(UUID id, UUID userId);

    List<TypingSession> findByUserIdAndStatusOrderByCompletedAtDesc(UUID userId, String status);
}
