package com.masterenglish.api.modules.vocabulary.repository;

import com.masterenglish.api.modules.vocabulary.entity.DeckWord;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface DeckWordRepository extends JpaRepository<DeckWord, DeckWord.DeckWordId> {
    List<DeckWord> findByIdDeckIdOrderByPositionAsc(UUID deckId);

    long countByIdDeckId(UUID deckId);

    @Query(
            "SELECT dw.id.deckId, count(dw) FROM DeckWord dw WHERE dw.id.deckId IN :deckIds GROUP BY dw.id.deckId")
    List<Object[]> countByDeckIds(@Param("deckIds") Collection<UUID> deckIds);

    void deleteByIdDeckId(UUID deckId);
}
