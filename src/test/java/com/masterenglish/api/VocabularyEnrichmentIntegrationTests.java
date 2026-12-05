package com.masterenglish.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.security.RoleCode;
import com.masterenglish.api.common.storage.PronunciationStorage;
import com.masterenglish.api.modules.content.entity.ContentSource;
import com.masterenglish.api.modules.content.repository.ContentItemRepository;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.repository.ContentSourceLinkRepository;
import com.masterenglish.api.modules.content.repository.ContentSourceRepository;
import com.masterenglish.api.modules.content.repository.MediaAssetRepository;
import com.masterenglish.api.modules.content.service.ContentAuthoringService;
import com.masterenglish.api.modules.content.service.PronunciationService;
import com.masterenglish.api.modules.content.service.VocabularyEnrichmentService;
import com.masterenglish.api.modules.content.service.VocabularyEnrichmentService.EntryStatus;
import com.masterenglish.api.modules.content.service.impl.VocabularyEnrichmentServiceImpl;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.RoleRepository;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.modules.vocabulary.service.VocabularyQueryService;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class VocabularyEnrichmentIntegrationTests {

    private static final String BUCKET = "masterenglish-media-dev";

    @Autowired private VocabularyEnrichmentService enrichmentService;
    @Autowired private ContentAuthoringService authoringService;
    @Autowired private ContentSourceRepository sourceRepository;
    @Autowired private ContentItemRepository itemRepository;
    @Autowired private ContentRevisionRepository revisionRepository;
    @Autowired private ContentSourceLinkRepository sourceLinkRepository;
    @Autowired private MediaAssetRepository mediaAssetRepository;
    @Autowired private PronunciationService pronunciationService;
    @Autowired private VocabularyQueryService vocabularyQueryService;
    @Autowired private IdentityEvents identityEvents;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private ObjectMapper mapper;
    @MockitoBean private PronunciationStorage storage;

    private User author;
    private User reviewer;
    private ContentSource baseSource;

    @BeforeEach
    void setUp() {
        cleanUp();
        when(storage.bucket()).thenReturn(BUCKET);
        when(storage.signGet(anyString()))
                .thenAnswer(
                        inv ->
                                URI.create(
                                        "http://127.0.0.1:19000/"
                                                + BUCKET
                                                + "/"
                                                + inv.getArgument(0)));

        transactionTemplate.execute(
                status -> {
                    Role contentAdmin =
                            roleRepository.findByCode(RoleCode.CONTENT_ADMIN).orElseThrow();
                    author =
                            saveAdmin(
                                    "author-enrich-" + UUID.randomUUID() + "@example.com",
                                    contentAdmin);
                    reviewer =
                            saveAdmin(
                                    "reviewer-enrich-" + UUID.randomUUID() + "@example.com",
                                    contentAdmin);
                    baseSource =
                            sourceRepository.save(
                                    new ContentSource(
                                            UUID.randomUUID(),
                                            "Base ViEn 500",
                                            "SELF_AUTHORED",
                                            null,
                                            "MasterEnglish",
                                            "CC-BY-4.0",
                                            null,
                                            "MasterEnglish Team",
                                            null,
                                            "ACTIVE",
                                            author.getId()));
                    return null;
                });
    }

    private User saveAdmin(String email, Role role) {
        User u =
                new User(
                        email,
                        "$2a$12$D4YF1N6gL/x5U12345678u0w7W.zZ6t1m7U9y9X3mN.rLw5QkOe",
                        "Admin",
                        "Enrich");
        u.addRole(role);
        u.markEmailVerified(Instant.now());
        return userRepository.saveAndFlush(u);
    }

    private void cleanUp() {
        transactionTemplate.execute(
                status -> {
                    jdbc.execute(
                            """
                            TRUNCATE TABLE
                                user_word_progress,
                                deck_words,
                                word_sense_examples,
                                decks,
                                word_senses,
                                words,
                                word_pronunciations,
                                revision_media_refs,
                                revision_dependencies,
                                content_source_links,
                                content_revisions,
                                content_items,
                                media_assets,
                                content_sources
                            CASCADE
                            """);
                    return null;
                });
    }

    @Test
    void dryRunAndApplyEnrichesWordsPreservesIdsDecksAndIsIdempotent(@TempDir Path dir)
            throws Exception {
        UUID accountId = UUID.randomUUID();
        UUID sense1Id = UUID.randomUUID();
        UUID sense2Id = UUID.randomUUID();
        UUID exampleId = UUID.randomUUID();

        UUID accountOldRevId =
                createPublishedWord(
                        accountId,
                        "vi_en_500_v1",
                        "vi500-account",
                        Map.of(
                                "lemma",
                                "account",
                                "language_code",
                                "en",
                                "senses",
                                List.of(
                                        Map.of(
                                                "id",
                                                sense1Id.toString(),
                                                "sense_no",
                                                1,
                                                "part_of_speech",
                                                "NOUN",
                                                "cefr_level",
                                                "A2",
                                                "meaning_vi",
                                                "tài khoản",
                                                "examples",
                                                List.of(
                                                        Map.of(
                                                                "id",
                                                                exampleId.toString(),
                                                                "position",
                                                                1,
                                                                "example_en",
                                                                "Create a new account.",
                                                                "example_vi",
                                                                "Tạo một tài khoản mới."))),
                                        Map.of(
                                                "id",
                                                sense2Id.toString(),
                                                "sense_no",
                                                2,
                                                "part_of_speech",
                                                "VERB",
                                                "cefr_level",
                                                "B1",
                                                "meaning_vi",
                                                "chiếm tỷ lệ"))));

        UUID recordId = UUID.randomUUID();
        UUID recordSenseId = UUID.randomUUID();
        createPublishedWord(
                recordId,
                "vi_en_500_v1",
                "vi500-record",
                Map.of(
                        "lemma",
                        "record",
                        "language_code",
                        "en",
                        "senses",
                        List.of(
                                Map.of(
                                        "id",
                                        recordSenseId.toString(),
                                        "sense_no",
                                        1,
                                        "part_of_speech",
                                        "NOUN",
                                        "cefr_level",
                                        "A2",
                                        "meaning_vi",
                                        "hồ sơ, bản ghi"))));

        // Deck ghim revision cũ (accountOldRevId) vẫn phải đọc được sau khi cập nhật revision mới.
        UUID deckId = UUID.randomUUID();
        String deckJson =
                mapper.writeValueAsString(
                        Map.of(
                                "title",
                                "Deck ghim revision cũ",
                                "description",
                                "Deck test",
                                "level",
                                "A2",
                                "members",
                                List.of(
                                        Map.of(
                                                "word_id",
                                                accountId.toString(),
                                                "word_sense_id",
                                                sense1Id.toString(),
                                                "pinned_word_revision_id",
                                                accountOldRevId.toString(),
                                                "position",
                                                1))));
        var deckItem =
                authoringService.createItemWithDraft(
                        deckId,
                        "DECK",
                        author.getId(),
                        "vi_en_500_v1",
                        "deck-pinned",
                        deckJson,
                        "Deck pinned old rev",
                        baseSource.getId());
        UUID deckRevId =
                revisionRepository
                        .findByContentItemIdOrderByVersionNoDesc(deckItem.getId())
                        .getFirst()
                        .getId();
        authoringService.submitForReview(deckRevId, author.getId());
        authoringService.approve(deckRevId, reviewer.getId(), "Approve deck");
        authoringService.publish(deckRevId, reviewer.getId());

        byte[] accountMp3 = mp3Bytes("account");
        byte[] recordMp3 = mp3Bytes("record");
        Files.write(dir.resolve("account.mp3"), accountMp3);
        Files.write(dir.resolve("record.mp3"), recordMp3);

        Path manifest = dir.resolve("manifest.json");
        Files.writeString(
                manifest,
                mapper.writeValueAsString(
                        Map.ofEntries(
                                Map.entry("schemaVersion", 1),
                                Map.entry("bundleType", "masterenglish-vocab-enrich-v1"),
                                Map.entry("namespace", "vi_en_500_v1"),
                                Map.entry("locale", "en-GB"),
                                Map.entry("voiceId", "en_GB-cori-high"),
                                Map.entry(
                                        "modelSha256",
                                        "470b4dd634c98f8a4850d7626ffc3dfc90774628eeef6605a6dd8f88f30a5903"),
                                Map.entry(
                                        "sourceUrl", "https://huggingface.co/rhasspy/piper-voices"),
                                Map.entry("licenseCode", "PIPER_MODEL_CARD_PUBLIC_DOMAIN_DATASET"),
                                Map.entry("attribution", "Synthetic UK voice for testing."),
                                Map.entry(
                                        "dictionarySource",
                                        Map.of(
                                                "title",
                                                "MasterEnglish Enrich Definitions",
                                                "sourceType",
                                                "SELF_AUTHORED",
                                                "licenseCode",
                                                "CC-BY-4.0",
                                                "attribution",
                                                "MasterEnglish Curriculum Team")),
                                Map.entry(
                                        "entries",
                                        List.of(
                                                Map.of(
                                                        "externalKey",
                                                        "vi500-account",
                                                        "lemma",
                                                        "account",
                                                        "ipa",
                                                        "/əˈkaʊnt/",
                                                        "audioFile",
                                                        "account.mp3",
                                                        "durationMs",
                                                        850,
                                                        "sha256",
                                                        sha256Hex(accountMp3),
                                                        "senses",
                                                        List.of(
                                                                Map.of(
                                                                        "senseNo",
                                                                        1,
                                                                        "definitionEn",
                                                                        "a registered user profile for a service"),
                                                                Map.of(
                                                                        "senseNo",
                                                                        2,
                                                                        "definitionEn",
                                                                        "to form a particular part or amount of something"))),
                                                Map.of(
                                                        "externalKey",
                                                        "vi500-record",
                                                        "lemma",
                                                        "record",
                                                        "ipa",
                                                        "/ˈrek.ɔːd/",
                                                        "audioFile",
                                                        "record.mp3",
                                                        "durationMs",
                                                        820,
                                                        "sha256",
                                                        sha256Hex(recordMp3),
                                                        "senses",
                                                        List.of(
                                                                Map.of(
                                                                        "partOfSpeech",
                                                                        "NOUN",
                                                                        "meaningVi",
                                                                        "hồ sơ, bản ghi",
                                                                        "definitionEn",
                                                                        "an official written report or piece of information"))))))));

        var dry = enrichmentService.dryRun(manifest);
        assertThat(dry.actionCount()).isEqualTo(2);
        assertThat(dry.issueCount()).isZero();

        var applied = enrichmentService.apply(manifest, author.getEmail(), reviewer.getEmail());
        assertThat(applied.actionCount()).isEqualTo(2);
        assertThat(applied.issueCount()).isZero();
        verify(storage, times(2)).put(anyString(), any(Path.class), anyString());

        var detail = vocabularyQueryService.getWordDetail(accountId);
        assertThat(detail.ipa()).isEqualTo("/əˈkaʊnt/");
        assertThat(detail.audioUrl()).startsWith("/api/v1/vocabulary/pronunciations/");
        assertThat(detail.senses()).hasSize(2);
        assertThat(detail.senses().get(0).id()).isEqualTo(sense1Id);
        assertThat(detail.senses().get(0).meaningVi()).isEqualTo("tài khoản");
        assertThat(detail.senses().get(0).definitionEn())
                .isEqualTo("a registered user profile for a service");
        assertThat(detail.senses().get(1).id()).isEqualTo(sense2Id);
        assertThat(detail.senses().get(1).definitionEn())
                .isEqualTo("to form a particular part or amount of something");

        UUID accountNewRevId = applied.entries().getFirst().newRevisionId();
        assertThat(accountNewRevId).isNotNull().isNotEqualTo(accountOldRevId);
        assertThat(pronunciationService.audioUrl(accountId, accountNewRevId)).isNotNull();
        assertThat(vocabularyQueryService.getDeckDetail(deckId).cardCount()).isEqualTo(1L);

        // Idempotent rerun: 0 updates, 0 extra uploads.
        var dryAfter = enrichmentService.dryRun(manifest);
        assertThat(dryAfter.alreadyCompleteCount()).isEqualTo(2);
        assertThat(dryAfter.actionCount()).isZero();

        var appliedAgain =
                enrichmentService.apply(manifest, author.getEmail(), reviewer.getEmail());
        assertThat(appliedAgain.alreadyCompleteCount()).isEqualTo(2);
        assertThat(appliedAgain.actionCount()).isZero();
        verify(storage, times(2)).put(anyString(), any(Path.class), anyString());
    }

    @Test
    void dryRunDetectsMissingKeyDuplicateDraftConflictAndInvalidAudio(@TempDir Path dir)
            throws Exception {
        UUID draftWordId = UUID.randomUUID();
        String draftJson =
                mapper.writeValueAsString(
                        Map.of(
                                "lemma",
                                "open",
                                "language_code",
                                "en",
                                "senses",
                                List.of(
                                        Map.of(
                                                "id",
                                                UUID.randomUUID().toString(),
                                                "sense_no",
                                                1,
                                                "part_of_speech",
                                                "VERB",
                                                "cefr_level",
                                                "A1",
                                                "meaning_vi",
                                                "mở"))));
        authoringService.createItemWithDraft(
                draftWordId,
                "WORD",
                author.getId(),
                "vi_en_500_v1",
                "vi500-draft",
                draftJson,
                "Unpublished word",
                baseSource.getId());

        byte[] mp3 = mp3Bytes("bad");
        Files.write(dir.resolve("bad.mp3"), mp3);
        Path manifest = dir.resolve("bad-manifest.json");

        // Tạo thêm từ có sẵn nhưng checksum MP3 sai
        UUID badAudioId = UUID.randomUUID();
        createPublishedWord(
                badAudioId,
                "vi_en_500_v1",
                "vi500-bad-audio",
                Map.of(
                        "lemma",
                        "bad",
                        "language_code",
                        "en",
                        "senses",
                        List.of(
                                Map.of(
                                        "id",
                                        UUID.randomUUID().toString(),
                                        "sense_no",
                                        1,
                                        "part_of_speech",
                                        "ADJECTIVE",
                                        "cefr_level",
                                        "A1",
                                        "meaning_vi",
                                        "tệ"))));

        Files.writeString(
                manifest,
                mapper.writeValueAsString(
                        Map.of(
                                "schemaVersion",
                                1,
                                "bundleType",
                                "masterenglish-vocab-enrich-v1",
                                "namespace",
                                "vi_en_500_v1",
                                "locale",
                                "en-GB",
                                "voiceId",
                                "en_GB-cori-high",
                                "modelSha256",
                                "470b4dd634c98f8a4850d7626ffc3dfc90774628eeef6605a6dd8f88f30a5903",
                                "sourceUrl",
                                "https://huggingface.co/rhasspy/piper-voices",
                                "licenseCode",
                                "PIPER_MODEL_CARD_PUBLIC_DOMAIN_DATASET",
                                "attribution",
                                "Test",
                                "entries",
                                List.of(
                                        Map.of("externalKey", "vi500-draft", "lemma", "open"),
                                        Map.of("externalKey", "vi500-draft", "lemma", "open"),
                                        Map.of("externalKey", "vi500-missing", "lemma", "missing"),
                                        Map.of(
                                                "externalKey",
                                                "vi500-bad-audio",
                                                "lemma",
                                                "bad",
                                                "audioFile",
                                                "bad.mp3",
                                                "durationMs",
                                                500,
                                                "sha256",
                                                "0".repeat(64))))));

        var report = enrichmentService.dryRun(manifest);
        assertThat(report.entries().stream().map(e -> e.status()))
                .containsExactly(
                        EntryStatus.DRAFT_CONFLICT,
                        EntryStatus.DUPLICATE_KEY,
                        EntryStatus.MISSING_KEY,
                        EntryStatus.INVALID_AUDIO);
    }

    @Test
    void localProfileRejectsProductionBucketBeforeAnyWrite(@TempDir Path dir) throws Exception {
        PronunciationStorage prodStorage = mock(PronunciationStorage.class);
        when(prodStorage.bucket()).thenReturn("masterenglish-media-production");

        @SuppressWarnings("unchecked")
        ObjectProvider<PronunciationStorage> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(prodStorage);

        var env =
                new MockEnvironment()
                        .withProperty("app.storage.r2.endpoint", "https://r2.example.com");
        env.setActiveProfiles("local");

        var guarded =
                new VocabularyEnrichmentServiceImpl(
                        provider,
                        itemRepository,
                        revisionRepository,
                        sourceLinkRepository,
                        sourceRepository,
                        mediaAssetRepository,
                        null,
                        authoringService,
                        pronunciationService,
                        identityEvents,
                        mapper,
                        transactionTemplate,
                        env);

        byte[] mp3 = mp3Bytes("guard");
        Files.write(dir.resolve("guard.mp3"), mp3);
        Path manifest = dir.resolve("guard-manifest.json");
        Files.writeString(
                manifest,
                mapper.writeValueAsString(
                        Map.of(
                                "schemaVersion",
                                1,
                                "bundleType",
                                "masterenglish-vocab-enrich-v1",
                                "namespace",
                                "vi_en_500_v1",
                                "locale",
                                "en-GB",
                                "voiceId",
                                "en_GB-cori-high",
                                "modelSha256",
                                "470b4dd634c98f8a4850d7626ffc3dfc90774628eeef6605a6dd8f88f30a5903",
                                "sourceUrl",
                                "https://huggingface.co/rhasspy/piper-voices",
                                "licenseCode",
                                "PIPER_MODEL_CARD_PUBLIC_DOMAIN_DATASET",
                                "attribution",
                                "Test",
                                "entries",
                                List.of(
                                        Map.of(
                                                "externalKey",
                                                "vi500-guard",
                                                "lemma",
                                                "guard",
                                                "audioFile",
                                                "guard.mp3",
                                                "durationMs",
                                                500,
                                                "sha256",
                                                sha256Hex(mp3))))));

        assertThatThrownBy(() -> guarded.apply(manifest, author.getEmail(), reviewer.getEmail()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("production");
        verify(prodStorage).bucket();
        verifyNoMoreInteractions(prodStorage);
    }

    private UUID createPublishedWord(
            UUID wordId, String namespace, String externalKey, Map<String, Object> data)
            throws Exception {
        var created =
                authoringService.createItemWithDraft(
                        wordId,
                        "WORD",
                        author.getId(),
                        namespace,
                        externalKey,
                        mapper.writeValueAsString(data),
                        "Initial seed",
                        baseSource.getId());
        UUID revId =
                revisionRepository
                        .findByContentItemIdOrderByVersionNoDesc(created.getId())
                        .getFirst()
                        .getId();
        authoringService.submitForReview(revId, author.getId());
        authoringService.approve(revId, reviewer.getId(), "Initial approve");
        return authoringService.publish(revId, reviewer.getId()).getId();
    }

    private static byte[] mp3Bytes(String seed) {
        byte[] bytes = new byte[256];
        bytes[0] = 'I';
        bytes[1] = 'D';
        bytes[2] = '3';
        byte[] payload = seed.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        System.arraycopy(payload, 0, bytes, 10, Math.min(payload.length, 64));
        return bytes;
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
