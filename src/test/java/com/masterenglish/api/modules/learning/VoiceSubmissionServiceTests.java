package com.masterenglish.api.modules.learning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.error.RateLimitExceededException;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.events.IdentityEvents.UserLabel;
import com.masterenglish.api.common.events.VocabularyEvents;
import com.masterenglish.api.common.events.VocabularyEvents.WordSummaryView;
import com.masterenglish.api.common.storage.StorageDisabledException;
import com.masterenglish.api.common.storage.StorageObjectNotFoundException;
import com.masterenglish.api.common.storage.VoiceAudioStorage;
import com.masterenglish.api.modules.learning.entity.VocabVoiceSubmission;
import com.masterenglish.api.modules.learning.entity.VoiceReviewStatus;
import com.masterenglish.api.modules.learning.repository.VocabVoiceSubmissionRepository;
import com.masterenglish.api.modules.learning.service.impl.VoiceSubmissionServiceImpl;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class VoiceSubmissionServiceTests {

    private static final byte[] WEBM_HEADER =
            new byte[] {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 1, 2, 3, 4};

    private VocabVoiceSubmissionRepository repository;
    private VoiceAudioStorage storage;
    private VocabularyEvents vocabularyEvents;
    private IdentityEvents identityEvents;
    private VoiceSubmissionServiceImpl service;

    @BeforeEach
    void setUp() {
        repository = mock(VocabVoiceSubmissionRepository.class);
        storage = mock(VoiceAudioStorage.class);
        vocabularyEvents = mock(VocabularyEvents.class);
        identityEvents = mock(IdentityEvents.class);
        when(storage.isAvailable()).thenReturn(true);
        when(repository.reserveUpload(any(), any(), any())).thenReturn(1);
        when(repository.save(any(VocabVoiceSubmission.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(repository.saveAndFlush(any(VocabVoiceSubmission.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        TransactionTemplate transactions =
                new TransactionTemplate() {
                    @Override
                    public <T> T execute(TransactionCallback<T> action) {
                        return action.doInTransaction(new SimpleTransactionStatus());
                    }
                };
        service =
                new VoiceSubmissionServiceImpl(
                        repository, storage, vocabularyEvents, identityEvents, transactions);
    }

    @Test
    void submitCreatesPendingSubmissionForValidWebmClip() {
        UUID userId = UUID.randomUUID();
        UUID wordId = UUID.randomUUID();
        when(repository.findByUserIdAndWordIdAndStatus(userId, wordId, VoiceReviewStatus.PENDING))
                .thenReturn(Optional.empty());
        when(vocabularyEvents.findWordSummaries(Set.of(wordId)))
                .thenReturn(
                        Map.of(
                                wordId,
                                new WordSummaryView(
                                        wordId, "abandon", "/əˈbændən/", "/api/audio")));

        MockMultipartFile file =
                new MockMultipartFile("file", "clip.webm", "audio/webm;codecs=opus", WEBM_HEADER);

        var dto = service.submit(userId, wordId, 4200, file);

        assertThat(dto.wordId()).isEqualTo(wordId);
        assertThat(dto.lemma()).isEqualTo("abandon");
        assertThat(dto.status()).isEqualTo("PENDING");
        assertThat(dto.mimeType()).isEqualTo("audio/webm");
        assertThat(dto.durationMs()).isEqualTo(4200);
        verify(vocabularyEvents).requireWord(wordId);
        verify(storage).put(anyString(), any(), org.mockito.ArgumentMatchers.eq("audio/webm"));
    }

    @Test
    void submitReplacesExistingPendingAndDeletesOldStorageKey() {
        UUID userId = UUID.randomUUID();
        UUID wordId = UUID.randomUUID();
        UUID existingId = UUID.randomUUID();
        VocabVoiceSubmission pending =
                new VocabVoiceSubmission(
                        existingId,
                        userId,
                        wordId,
                        "voice-submissions/u/old.webm",
                        "audio/webm",
                        100L,
                        2000,
                        Instant.now().minusSeconds(60));
        when(repository.findByUserIdAndWordIdAndStatus(userId, wordId, VoiceReviewStatus.PENDING))
                .thenReturn(Optional.of(pending));
        when(vocabularyEvents.findWordSummaries(Set.of(wordId))).thenReturn(Map.of());

        MockMultipartFile file =
                new MockMultipartFile("file", "new.webm", "audio/webm", WEBM_HEADER);

        var dto = service.submit(userId, wordId, 5100, file);

        assertThat(dto.id()).isEqualTo(existingId);
        assertThat(dto.durationMs()).isEqualTo(5100);
        verify(storage).delete("voice-submissions/u/old.webm");
    }

    @Test
    void submitRejectsSpoofedMagicBytesAndDurationOverLimit() {
        UUID userId = UUID.randomUUID();
        UUID wordId = UUID.randomUUID();

        MockMultipartFile badBytes =
                new MockMultipartFile(
                        "file", "fake.webm", "audio/webm", "not-a-webm-file".getBytes());

        assertThatThrownBy(() -> service.submit(userId, wordId, 3000, badBytes))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        MockMultipartFile validFile =
                new MockMultipartFile("file", "clip.webm", "audio/webm", WEBM_HEADER);

        assertThatThrownBy(() -> service.submit(userId, wordId, 15001, validFile))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
        verify(storage, never()).put(anyString(), any(), anyString());
    }

    @Test
    void submitThrows429WhenHourlyLimitExceeded() {
        UUID userId = UUID.randomUUID();
        UUID wordId = UUID.randomUUID();
        when(repository.reserveUpload(any(), any(), any())).thenReturn(0);
        MockMultipartFile validFile =
                new MockMultipartFile("file", "clip.webm", "audio/webm", WEBM_HEADER);

        assertThatThrownBy(() -> service.submit(userId, wordId, 2000, validFile))
                .isInstanceOf(RateLimitExceededException.class);
        verify(storage, never()).put(anyString(), any(), anyString());
    }

    @Test
    void submitMapsConcurrentPendingConstraintTo409AndDeletesUploadedObject() {
        UUID userId = UUID.randomUUID();
        UUID wordId = UUID.randomUUID();
        when(repository.findByUserIdAndWordIdAndStatus(userId, wordId, VoiceReviewStatus.PENDING))
                .thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(VocabVoiceSubmission.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate pending"));
        MockMultipartFile validFile =
                new MockMultipartFile("file", "clip.webm", "audio/webm", WEBM_HEADER);

        assertThatThrownBy(() -> service.submit(userId, wordId, 2000, validFile))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
        verify(storage).delete(anyString());
    }

    @Test
    void submitThrows503WhenStorageIsUnavailable() {
        when(storage.isAvailable()).thenReturn(false);
        MockMultipartFile validFile =
                new MockMultipartFile("file", "clip.webm", "audio/webm", WEBM_HEADER);

        assertThatThrownBy(
                        () -> service.submit(UUID.randomUUID(), UUID.randomUUID(), 2000, validFile))
                .isInstanceOf(StorageDisabledException.class);
    }

    @Test
    void loadOwnedAudioRejectsNonOwnerWithNotFoundAndMapsMissingObjectTo404() {
        UUID ownerId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        UUID submissionId = UUID.randomUUID();
        VocabVoiceSubmission submission =
                new VocabVoiceSubmission(
                        submissionId,
                        ownerId,
                        UUID.randomUUID(),
                        "voice-submissions/u/a.webm",
                        "audio/webm",
                        8L,
                        2000,
                        Instant.now());
        when(repository.findById(submissionId)).thenReturn(Optional.of(submission));

        assertThatThrownBy(() -> service.loadOwnedAudio(otherId, submissionId))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        when(storage.openStream("voice-submissions/u/a.webm"))
                .thenThrow(new StorageObjectNotFoundException("missing"));
        assertThatThrownBy(() -> service.loadOwnedAudio(ownerId, submissionId))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        doReturn(new ByteArrayInputStream(WEBM_HEADER))
                .when(storage)
                .openStream("voice-submissions/u/a.webm");
        var content = service.loadOwnedAudio(ownerId, submissionId);
        assertThat(content.bytes()).containsExactly(WEBM_HEADER);
    }

    @Test
    void reviewSubmissionGradesAndRejectsPendingDecision() {
        UUID submissionId = UUID.randomUUID();
        UUID learnerId = UUID.randomUUID();
        UUID reviewerId = UUID.randomUUID();
        UUID wordId = UUID.randomUUID();
        VocabVoiceSubmission submission =
                new VocabVoiceSubmission(
                        submissionId,
                        learnerId,
                        wordId,
                        "voice-submissions/u/a.webm",
                        "audio/webm",
                        8L,
                        2000,
                        Instant.now());
        when(repository.findByIdForUpdate(submissionId)).thenReturn(Optional.of(submission));
        when(vocabularyEvents.findWordSummaries(Set.of(wordId))).thenReturn(Map.of());
        when(identityEvents.findUserLabels(Set.of(learnerId, reviewerId)))
                .thenReturn(
                        Map.of(
                                learnerId, new UserLabel("learner@test.com", "Hoc Vien"),
                                reviewerId, new UserLabel("teacher@test.com", "Giao Vien")));

        assertThatThrownBy(
                        () ->
                                service.reviewSubmission(
                                        submissionId,
                                        reviewerId,
                                        "PENDING",
                                        "ok",
                                        submission.getUpdatedAt()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        var graded =
                service.reviewSubmission(
                        submissionId,
                        reviewerId,
                        "PASS",
                        "  Phát âm rõ ràng  ",
                        submission.getUpdatedAt());
        assertThat(graded.status()).isEqualTo("PASS");
        assertThat(graded.feedbackNote()).isEqualTo("Phát âm rõ ràng");
        assertThat(graded.reviewerEmail()).isEqualTo("teacher@test.com");

        var regraded =
                service.reviewSubmission(
                        submissionId,
                        reviewerId,
                        "NEEDS_PRACTICE",
                        "Chú ý âm cuối",
                        submission.getUpdatedAt());
        assertThat(regraded.status()).isEqualTo("NEEDS_PRACTICE");
        assertThat(regraded.feedbackNote()).isEqualTo("Chú ý âm cuối");
    }

    @Test
    void reviewRejectsRecordingReplacedSinceTeacherLoadedIt() {
        UUID id = UUID.randomUUID();
        Instant original = Instant.parse("2026-01-01T00:00:00Z");
        var submission =
                new VocabVoiceSubmission(
                        id,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "old.webm",
                        "audio/webm",
                        8,
                        1000,
                        original);
        submission.replacePendingRecording(
                "new.webm", "audio/webm", 8, 1000, original.plusSeconds(1));
        when(repository.findByIdForUpdate(id)).thenReturn(Optional.of(submission));

        assertThatThrownBy(
                        () -> service.reviewSubmission(id, UUID.randomUUID(), "PASS", "", original))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
        assertThat(submission.getStatus()).isEqualTo(VoiceReviewStatus.PENDING);
        verify(repository, never()).saveAndFlush(any());
    }
}
