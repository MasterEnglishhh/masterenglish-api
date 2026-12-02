package com.masterenglish.api.modules.vocabulary.repository;

import com.masterenglish.api.modules.vocabulary.entity.Word;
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
public interface WordRepository extends JpaRepository<Word, UUID> {

    @Query(value = "SELECT pg_try_advisory_xact_lock(63264573194821001)", nativeQuery = true)
    boolean tryLockStarterImport();

    @Query("SELECT w.publishedRevisionId FROM Word w WHERE w.id = :wordId")
    Optional<UUID> findPublishedRevisionId(@Param("wordId") UUID wordId);

    @Query("SELECT w FROM Word w JOIN CatalogVisibleItem i ON i.id = w.id")
    Page<Word> findAllActive(Pageable pageable);

    @Query(
            "SELECT DISTINCT w FROM Word w "
                    + "JOIN WordSense s ON s.wordId = w.id "
                    + "JOIN CatalogVisibleItem i ON i.id = w.id "
                    + "WHERE s.archived = false "
                    + "AND lower(w.lemma) LIKE :qPattern ESCAPE '\\'")
    Page<Word> searchByLemmaPrefix(@Param("qPattern") String qPattern, Pageable pageable);

    @Query(
            "SELECT DISTINCT w FROM Word w "
                    + "JOIN WordSense s ON s.wordId = w.id "
                    + "JOIN CatalogVisibleItem i ON i.id = w.id "
                    + "WHERE s.archived = false "
                    + "AND (CAST(:qPattern AS string) IS NULL OR lower(w.lemma) LIKE CAST(:qPattern AS string) ESCAPE '\\') "
                    + "AND (:cefrLevel IS NULL OR s.cefrLevel = :cefrLevel) "
                    + "AND (:partOfSpeech IS NULL OR s.partOfSpeech = :partOfSpeech)")
    Page<Word> searchWords(
            @Param("qPattern") String qPattern,
            @Param("cefrLevel") String cefrLevel,
            @Param("partOfSpeech") String partOfSpeech,
            Pageable pageable);

    @Query(
            "SELECT w FROM Word w "
                    + "JOIN CatalogVisibleItem i ON i.id = w.id "
                    + "WHERE w.id = :id")
    Optional<Word> findActiveById(@Param("id") UUID id);

    @Query(
            "SELECT w FROM Word w "
                    + "JOIN CatalogVisibleItem i ON i.id = w.id "
                    + "WHERE w.id IN :ids")
    List<Word> findAllActiveByIds(@Param("ids") Collection<UUID> ids);
}
