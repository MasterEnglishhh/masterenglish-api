package com.masterenglish.api.modules.vocabulary.repository;

import com.masterenglish.api.modules.vocabulary.entity.Deck;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface DeckRepository extends JpaRepository<Deck, UUID> {

    @Query("SELECT d FROM Deck d JOIN CatalogVisibleItem i ON i.id = d.id")
    Page<Deck> findAllActive(Pageable pageable);

    @Query(
            "SELECT d FROM Deck d "
                    + "JOIN CatalogVisibleItem i ON i.id = d.id "
                    + "WHERE lower(d.title) LIKE lower(concat('%', :q, '%'))")
    Page<Deck> searchByTitle(@Param("q") String q, Pageable pageable);

    @Query(
            "SELECT d FROM Deck d "
                    + "JOIN CatalogVisibleItem i ON i.id = d.id "
                    + "WHERE d.level = :level")
    Page<Deck> searchByLevel(@Param("level") String level, Pageable pageable);

    @Query(
            "SELECT d FROM Deck d "
                    + "JOIN CatalogVisibleItem i ON i.id = d.id "
                    + "WHERE lower(d.title) LIKE lower(concat('%', :q, '%')) "
                    + "AND d.level = :level")
    Page<Deck> searchByTitleAndLevel(
            @Param("q") String q, @Param("level") String level, Pageable pageable);

    @Query(
            "SELECT d FROM Deck d "
                    + "JOIN CatalogVisibleItem i ON i.id = d.id "
                    + "WHERE d.id = :id")
    Optional<Deck> findActiveById(@Param("id") UUID id);

    @Query(
            "SELECT d FROM Deck d "
                    + "JOIN CatalogVisibleItem i ON i.id = d.id "
                    + "WHERE d.id IN :ids")
    List<Deck> findAllActiveByIds(@Param("ids") Collection<UUID> ids);

    @Query(
            value =
                    """
                    SELECT DISTINCT d.*
                    FROM decks d
                    JOIN catalog_visible_items visible ON visible.id = d.id
                    JOIN deck_words membership ON membership.deck_id = d.id
                    JOIN word_senses sense ON sense.word_id = membership.word_id
                    JOIN catalog_visible_items word_visible ON word_visible.id = sense.word_id
                    WHERE sense.id IN :senseIds AND sense.is_archived = false
                    ORDER BY d.title, d.id
                    LIMIT 10
                    """,
            nativeQuery = true)
    List<Deck> findActiveByWordSenseIds(@Param("senseIds") Collection<UUID> senseIds);
}
