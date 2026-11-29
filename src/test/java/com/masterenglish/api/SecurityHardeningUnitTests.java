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
import com.masterenglish.api.common.events.VocabularyEvents;
import com.masterenglish.api.common.security.RoleCode;
import com.masterenglish.api.common.validation.NoHtmlValidator;
import com.masterenglish.api.modules.content.service.impl.WordCsvParser;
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
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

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
}
