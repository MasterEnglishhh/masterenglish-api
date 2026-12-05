package com.masterenglish.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.api.BoundedCache;
import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.api.SearchPatterns;
import com.masterenglish.api.common.api.WordSenseCardDto;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.SnapshotValidationRequested;
import com.masterenglish.api.common.events.EventReply;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.events.VocabularyEvents;
import com.masterenglish.api.common.security.RoleCode;
import com.masterenglish.api.common.storage.MediaStorage;
import com.masterenglish.api.common.validation.NoHtmlValidator;
import com.masterenglish.api.common.web.JsonRequestSizeFilter;
import com.masterenglish.api.modules.admin.dto.request.ArchiveItemRequest;
import com.masterenglish.api.modules.admin.dto.request.LockUserRequest;
import com.masterenglish.api.modules.admin.dto.request.ReviewDecisionRequest;
import com.masterenglish.api.modules.content.entity.ImportJob;
import com.masterenglish.api.modules.content.repository.ContentSourceRepository;
import com.masterenglish.api.modules.content.repository.ImportJobRepository;
import com.masterenglish.api.modules.content.repository.ImportJobRowRepository;
import com.masterenglish.api.modules.content.service.impl.ImportJobServiceImpl;
import com.masterenglish.api.modules.content.service.impl.ImportJobTxService;
import com.masterenglish.api.modules.content.service.impl.QuestionBankJsonParser;
import com.masterenglish.api.modules.content.service.impl.WordCsvParser;
import com.masterenglish.api.modules.identity.dto.request.LoginRequest;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.entity.UserStatus;
import com.masterenglish.api.modules.identity.repository.AuthSessionRepository;
import com.masterenglish.api.modules.identity.repository.RoleRepository;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.modules.identity.service.impl.UserAdminServiceImpl;
import com.masterenglish.api.modules.learning.repository.UserSavedWordRepository;
import com.masterenglish.api.modules.learning.repository.UserWordProgressRepository;
import com.masterenglish.api.modules.learning.service.impl.LearningDeckCardServiceImpl;
import com.masterenglish.api.modules.vocabulary.repository.WordSenseExampleRepository;
import com.masterenglish.api.modules.vocabulary.repository.WordSenseRepository;
import com.masterenglish.api.modules.vocabulary.service.impl.VocabularySnapshotValidator;
import jakarta.servlet.FilterChain;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

class SecurityHardeningUnitTests {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void searchPatternsEscapesLikeWildcardsAndBackslash() {
        assertThat(SearchPatterns.escapeLike("100%_a\\b")).isEqualTo("100\\%\\_a\\\\b");
        assertThat(SearchPatterns.lowerContainsPattern("  50%_Off\\  "))
                .isEqualTo("%50\\%\\_off\\\\%");
        assertThat(SearchPatterns.lowerPrefixPattern("Test_Word%")).isEqualTo("test\\_word\\%%");
        assertThat(SearchPatterns.lowerContainsPattern("   ")).isNull();
    }

    @Test
    void noHtmlValidatorRejectsTagsCommentsDoctypeAndControlCharsOnly() {
        assertThat(NoHtmlValidator.containsHtmlOrControlChars("<script>alert(1)</script>"))
                .isTrue();
        assertThat(NoHtmlValidator.containsHtmlOrControlChars("<svg/onload=alert(1)>")).isTrue();
        assertThat(NoHtmlValidator.containsHtmlOrControlChars("<img/src=x/onerror=alert(1)>"))
                .isTrue();
        assertThat(NoHtmlValidator.containsHtmlOrControlChars("<body/onload=1>")).isTrue();
        assertThat(NoHtmlValidator.containsHtmlOrControlChars("<b>hello</b>")).isTrue();
        assertThat(NoHtmlValidator.containsHtmlOrControlChars("<!-- comment -->")).isTrue();
        assertThat(NoHtmlValidator.containsHtmlOrControlChars("<!DOCTYPE html>")).isTrue();
        assertThat(NoHtmlValidator.containsHtmlOrControlChars("bad\u0007bell")).isTrue();

        assertThat(NoHtmlValidator.containsHtmlOrControlChars("x < y and y > 0")).isFalse();
        assertThat(NoHtmlValidator.containsHtmlOrControlChars("Line 1\n\tLine 2")).isFalse();
        assertThat(NoHtmlValidator.containsHtmlOrControlChars("Nguyễn Văn An")).isFalse();
    }

    @Test
    void boundedCacheEvictsWhenCapacityExceeded() {
        BoundedCache<Integer, String> cache = new BoundedCache<>(3);
        cache.put(1, "a");
        cache.put(2, "b");
        cache.put(3, "c");
        cache.put(4, "d");

        assertThat(cache.getIfPresent(1)).isNull();
        assertThat(cache.getIfPresent(4)).isEqualTo("d");
    }

    @Test
    void userAdminServiceCountsActiveOnlyAndBlocksSelfLockOrSelfDemotion() {
        UserRepository users = mock(UserRepository.class);
        AuthSessionRepository sessions = mock(AuthSessionRepository.class);
        RoleRepository roles = mock(RoleRepository.class);
        UserAdminServiceImpl service = new UserAdminServiceImpl(users, sessions, roles);

        when(users.countByStatus(UserStatus.ACTIVE)).thenReturn(7L);
        assertThat(service.countActiveUsers()).isEqualTo(7L);

        UUID adminId = UUID.randomUUID();
        assertThatThrownBy(
                        () ->
                                service.lockUser(
                                        adminId, "test", Instant.now().plusSeconds(60), adminId))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));

        Role sysRole = mock(Role.class);
        when(sysRole.getCode()).thenReturn(RoleCode.SYSTEM_ADMIN);
        User adminUser = new User("admin@example.com", "hash", "Admin", "Sys");
        adminUser.addRole(sysRole);
        when(users.findByIdForUpdate(adminId)).thenReturn(Optional.of(adminUser));
        assertThatThrownBy(
                        () -> service.updateUserRoles(adminId, List.of(RoleCode.LEARNER), adminId))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
    }

    @Test
    void wordCsvParserMarksHtmlAndControlCharactersAsInvalidRows() {
        WordCsvParser parser = new WordCsvParser(mapper);
        String csv =
                "lemma,part_of_speech,cefr_level,meaning_vi,example_en\n"
                        + "safe_word,NOUN,A1,từ an toàn,A safe example.\n"
                        + "<script>x</script>,NOUN,A1,mã độc,Bad example.\n"
                        + "control,VERB,B1,có ký tự điều khiển,Hello\u0007World\n";

        var result = parser.parse(csv.getBytes(StandardCharsets.UTF_8), Set.of());
        assertThat(result.totalRows()).isEqualTo(3);
        assertThat(result.validRows()).isEqualTo(1);
        assertThat(result.invalidRows()).isEqualTo(2);
        assertThat(result.rows().get(0).status()).isEqualTo("VALID");
        assertThat(result.rows().get(1).status()).isEqualTo("INVALID");
        assertThat(result.rows().get(2).status()).isEqualTo("INVALID");
    }

    @Test
    void vocabularySnapshotValidatorRejectsHtmlInWordAndDeckTextFields() throws Exception {
        VocabularySnapshotValidator validator =
                new VocabularySnapshotValidator(
                        mock(ContentEvents.class),
                        mapper,
                        mock(WordSenseRepository.class),
                        mock(WordSenseExampleRepository.class));

        UUID wordId = UUID.randomUUID();
        var badWord =
                mapper.readTree(
                        """
                        {
                          "lemma": "<img src=x onerror=alert(1)>",
                          "senses": [{
                            "id": "%s",
                            "sense_no": 1,
                            "part_of_speech": "NOUN",
                            "cefr_level": "A1",
                            "meaning_vi": "nghĩa"
                          }]
                        }
                        """
                                .formatted(UUID.randomUUID()));
        EventReply<Void> reply1 = new EventReply<>();

        var badDeck =
                mapper.readTree(
                        """
                        {
                          "title": "Deck <script>alert(1)</script>",
                          "members": []
                        }
                        """);
        var onMethod =
                VocabularySnapshotValidator.class.getDeclaredMethod(
                        "on", SnapshotValidationRequested.class);
        onMethod.setAccessible(true);

        assertThatThrownBy(
                        () -> {
                            try {
                                onMethod.invoke(
                                        validator,
                                        new SnapshotValidationRequested(
                                                wordId, "WORD", badWord, reply1));
                            } catch (java.lang.reflect.InvocationTargetException ite) {
                                throw ite.getCause();
                            }
                        })
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));

        EventReply<Void> reply2 = new EventReply<>();
        assertThatThrownBy(
                        () -> {
                            try {
                                onMethod.invoke(
                                        validator,
                                        new SnapshotValidationRequested(
                                                UUID.randomUUID(), "DECK", badDeck, reply2));
                            } catch (java.lang.reflect.InvocationTargetException ite) {
                                throw ite.getCause();
                            }
                        })
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
    }

    @Test
    void learningDeckCardServiceHandlesEmptyFilterAndHugePageOffsetSafely() {
        VocabularyEvents vocabulary = mock(VocabularyEvents.class);
        UserSavedWordRepository savedRepo = mock(UserSavedWordRepository.class);
        UserWordProgressRepository progressRepo = mock(UserWordProgressRepository.class);
        LearningDeckCardServiceImpl service =
                new LearningDeckCardServiceImpl(vocabulary, savedRepo, progressRepo);

        UUID userId = UUID.randomUUID();
        UUID deckId = UUID.randomUUID();
        when(vocabulary.getDeckCards(deckId)).thenReturn(List.of());

        PageResponse<WordSenseCardDto> emptyResult =
                service.getDeckCardsWithProgress(
                        userId, deckId, null, null, PageRequest.of(Integer.MAX_VALUE, 20));

        assertThat(emptyResult.items()).isEmpty();
        verify(savedRepo, never()).findByUserIdAndSenseIdIn(any(), any());
        verify(progressRepo, never()).findByUserIdAndSenseIdIn(any(), any());
        assertThatCode(
                        () ->
                                service.getDeckCardsWithProgress(
                                        userId,
                                        deckId,
                                        "C2",
                                        "NOUN",
                                        PageRequest.of(999_999_999, 50)))
                .doesNotThrowAnyException();
    }

    @Test
    void questionBankJsonParserRejectsHtmlInMaterialsBody() {
        QuestionBankJsonParser parser = new QuestionBankJsonParser(mapper);
        String json =
                """
                {
                  "schema_version": 1,
                  "items": [
                    {
                      "type": "QUESTION_GROUP",
                      "external_key": "grp-1",
                      "category": "TOEIC",
                      "part_number": 7,
                      "group_type": "PASSAGE",
                      "title": "Notice",
                      "materials": [
                        {
                          "material_type": "TEXT",
                          "usage_role": "STIMULUS",
                          "body": "Read this <svg/onload=alert(1)>"
                        }
                      ],
                      "children": [
                        { "prompt": "Question 1" },
                        { "prompt": "Question 2" }
                      ]
                    }
                  ]
                }
                """;

        var result =
                parser.parse(
                        json.getBytes(StandardCharsets.UTF_8),
                        Set.of(),
                        name -> java.util.List.of());
        assertThat(result.invalidRows()).isEqualTo(1);
        assertThat(result.rows().getFirst().errorsJson()).contains("materials");
    }

    @Test
    void importJobServiceValidatesNamespaceAndSanitizesOriginalFilename() {
        ImportJobRepository jobRepo = mock(ImportJobRepository.class);
        ImportJobRowRepository rowRepo = mock(ImportJobRowRepository.class);
        ContentSourceRepository sourceRepo = mock(ContentSourceRepository.class);
        ImportJobTxService txService = mock(ImportJobTxService.class);
        MediaStorage mediaStorage = mock(MediaStorage.class);
        when(mediaStorage.isAvailable()).thenReturn(true);
        when(mediaStorage.bucket()).thenReturn("temp-bucket");
        when(sourceRepo.findAll()).thenReturn(List.of());

        byte[] csvBytes =
                "lemma,part_of_speech,cefr_level,meaning_vi\nhello,NOUN,A1,xin chao\n"
                        .getBytes(StandardCharsets.UTF_8);
        when(mediaStorage.openStream(any())).thenReturn(new ByteArrayInputStream(csvBytes));

        ImportJobServiceImpl service =
                new ImportJobServiceImpl(
                        jobRepo,
                        rowRepo,
                        sourceRepo,
                        txService,
                        new WordCsvParser(mapper),
                        new QuestionBankJsonParser(mapper),
                        mock(IdentityEvents.class),
                        mapper,
                        mediaStorage,
                        mock(
                                com.masterenglish.api.modules.content.repository
                                        .MediaAssetRepository.class),
                        null);

        UUID actorId = UUID.randomUUID();
        assertThatThrownBy(
                        () ->
                                service.createWordCsvImportJob(
                                        actorId,
                                        UUID.randomUUID(),
                                        "../bad namespace",
                                        "words.csv",
                                        csvBytes))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));

        assertThatThrownBy(
                        () ->
                                service.createWordCsvImportJob(
                                        actorId,
                                        UUID.randomUUID(),
                                        "default",
                                        "<script>evil</script>.csv",
                                        csvBytes))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));

        assertThatThrownBy(
                        () ->
                                service.createWordCsvImportJob(
                                        actorId,
                                        UUID.randomUUID(),
                                        "default",
                                        "<svg/onload=1>.csv",
                                        csvBytes))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));

        AtomicReference<ImportJob> savedJob = new AtomicReference<>();
        when(txService.createJobWithRows(any(), any(), any()))
                .thenAnswer(
                        invocation -> {
                            ImportJob job = invocation.getArgument(0);
                            savedJob.set(job);
                            return job;
                        });
        when(txService.finishUpload(any(), any())).thenAnswer(invocation -> savedJob.get());

        var result =
                service.createWordCsvImportJob(
                        actorId,
                        UUID.randomUUID(),
                        " m08_vocab-1 ",
                        "C:\\fakepath\\words.csv",
                        csvBytes);

        assertThat(result.job().importNamespace()).isEqualTo("m08_vocab-1");
        assertThat(result.job().originalFilename()).isEqualTo("words.csv");
    }

    @Test
    void jsonRequestSizeFilterNormalizesRepeatedSlashesForAuthLimit() throws Exception {
        JsonRequestSizeFilter filter = new JsonRequestSizeFilter(JsonMapper.builder().build());
        byte[] twentyKiB = new byte[20 * 1024];
        Arrays.fill(twentyKiB, (byte) 'a');
        String payload = "{\"data\":\"" + new String(twentyKiB, StandardCharsets.US_ASCII) + "\"}";

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api//v1/auth/login");
        request.setContentType(MediaType.APPLICATION_JSON_VALUE);
        request.setContent(payload.getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain failIfReached =
                (req, res) -> {
                    throw new AssertionError("Normalized auth route must reject >16 KiB payload.");
                };

        filter.doFilter(request, response, failIfReached);
        assertThat(response.getStatus()).isEqualTo(413);
    }

    @Test
    void adminModerationDtosAndLoginRequestValidationWorkAsExpected() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();

            assertThat(validator.validate(new ReviewDecisionRequest("<svg/onload=alert(1)>")))
                    .isNotEmpty();
            assertThat(validator.validate(new ArchiveItemRequest("x".repeat(1001)))).isNotEmpty();
            assertThat(validator.validate(new LockUserRequest("<b>spam</b>", null))).isNotEmpty();
            assertThat(validator.validate(new ReviewDecisionRequest("Nội dung đạt chuẩn")))
                    .isEmpty();

            String nfd25 = Normalizer.normalize("é".repeat(25), Normalizer.Form.NFD);
            assertThat(nfd25.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(72);
            LoginRequest login = new LoginRequest("learner@example.com", nfd25);
            assertThat(validator.validate(login)).isEmpty();
        }
    }
}
