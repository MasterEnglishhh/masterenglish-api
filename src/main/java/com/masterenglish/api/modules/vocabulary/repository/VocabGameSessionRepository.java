package com.masterenglish.api.modules.vocabulary.repository;

import com.masterenglish.api.modules.vocabulary.entity.VocabGameSession;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VocabGameSessionRepository extends JpaRepository<VocabGameSession, UUID> {
  Optional<VocabGameSession> findByIdAndUserId(UUID id, UUID userId);
  List<VocabGameSession> findByUserIdAndGameTypeAndStatusOrderByCompletedAtDesc(
      UUID userId, String gameType, String status);
  List<VocabGameSession> findByUserIdAndStatusOrderByCompletedAtDesc(UUID userId, String status);
}
