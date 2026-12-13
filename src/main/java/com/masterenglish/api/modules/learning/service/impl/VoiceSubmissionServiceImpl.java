package com.masterenglish.api.modules.learning.service.impl;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.error.RateLimitExceededException;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.events.IdentityEvents.UserLabel;
import com.masterenglish.api.common.events.IdentityEvents.UserView;
import com.masterenglish.api.common.events.LearningEvents.AdminVoiceSubmissionView;
import com.masterenglish.api.common.events.LearningEvents.VoiceAudioContent;
import com.masterenglish.api.common.events.VocabularyEvents;
import com.masterenglish.api.common.events.VocabularyEvents.WordSummaryView;
import com.masterenglish.api.common.storage.StorageDisabledException;
import com.masterenglish.api.common.storage.StorageException;
import com.masterenglish.api.common.storage.StorageObjectNotFoundException;
import com.masterenglish.api.common.storage.VoiceAudioStorage;
import com.masterenglish.api.modules.learning.dto.response.VoiceSubmissionDto;
import com.masterenglish.api.modules.learning.entity.VocabVoiceSubmission;
import com.masterenglish.api.modules.learning.entity.VoiceReviewStatus;
import com.masterenglish.api.modules.learning.repository.VocabVoiceSubmissionRepository;
import com.masterenglish.api.modules.learning.service.VoiceSubmissionService;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Slf4j
@Service
public class VoiceSubmissionServiceImpl implements VoiceSubmissionService {

    public static final long MAX_AUDIO_BYTES = 2L * 1024 * 1024;
    public static final int MAX_DURATION_MS = 15_000;
    public static final long HOURLY_UPLOAD_LIMIT = 30L;
    private static final int MAX_FEEDBACK_LENGTH = 500;

    private static final Set<String> ALLOWED_MIME_TYPES =
            Set.of(
                    "audio/webm",
                    "audio/mp4",
                    "audio/x-m4a",
                    "audio/ogg",
                    "audio/mpeg",
                    "audio/wav",
                    "audio/x-wav");

    private final VocabVoiceSubmissionRepository repository;
    private final VoiceAudioStorage storage;
    private final VocabularyEvents vocabularyEvents;
    private final IdentityEvents identityEvents;
    private final TransactionTemplate transactions;

    public VoiceSubmissionServiceImpl(
            VocabVoiceSubmissionRepository repository,
            VoiceAudioStorage storage,
            VocabularyEvents vocabularyEvents,
            IdentityEvents identityEvents,
            TransactionTemplate transactions) {
        this.repository = Objects.requireNonNull(repository);
        this.storage = Objects.requireNonNull(storage);
        this.vocabularyEvents = Objects.requireNonNull(vocabularyEvents);
        this.identityEvents = Objects.requireNonNull(identityEvents);
        this.transactions = Objects.requireNonNull(transactions);
    }

    @Override
    public VoiceSubmissionDto submit(UUID userId, UUID wordId, int durationMs, MultipartFile file) {
        if (!storage.isAvailable()) {
            throw new StorageDisabledException("Voice audio storage is currently unavailable.");
        }
        if (wordId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Word id is required.");
        }
        if (durationMs <= 0 || durationMs > MAX_DURATION_MS) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Voice recording duration must be between 1 and 15000 ms.");
        }
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Audio file is required.");
        }
        long sizeBytes = file.getSize();
        if (sizeBytes <= 0 || sizeBytes > MAX_AUDIO_BYTES) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Audio file must not exceed 2 MiB.");
        }

        vocabularyEvents.requireWord(wordId);

        String normalizedMime = normalizeMimeType(file.getContentType());
        Path tempFile = null;
        String verifiedMime;
        long actualSize;
        String newStorageKey;
        try {
            tempFile = Files.createTempFile("vocab-voice-", ".tmp");
            file.transferTo(tempFile);
            actualSize = Files.size(tempFile);
            if (actualSize <= 0 || actualSize > MAX_AUDIO_BYTES) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR, "Audio file must not exceed 2 MiB.");
            }
            byte[] header = readHeaderBytes(tempFile, 16);
            verifiedMime = verifyAudioSignature(normalizedMime, header);
            Instant now = Instant.now();
            Integer reserved =
                    transactions.execute(
                            status ->
                                    repository.reserveUpload(userId, now, now.minusSeconds(3600)));
            if (reserved == null || reserved == 0) {
                throw new RateLimitExceededException(
                        60, "Too many voice submissions. Please wait before uploading again.");
            }
            String ext = extensionForMime(verifiedMime);
            newStorageKey = "voice-submissions/" + userId + "/" + UUID.randomUUID() + "." + ext;
            // Perform object storage I/O outside any DB transaction to avoid holding Hikari
            // connections.
            storage.put(newStorageKey, tempFile, verifiedMime);
        } catch (IOException e) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Failed to read uploaded audio file.");
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException ignored) {
                    // temp file cleanup best-effort
                }
            }
        }

        PersistedResult persisted;
        try {
            persisted =
                    transactions.execute(
                            status ->
                                    upsertPendingSubmission(
                                            userId,
                                            wordId,
                                            newStorageKey,
                                            verifiedMime,
                                            actualSize,
                                            durationMs));
        } catch (DataIntegrityViolationException ex) {
            deleteQuietly(newStorageKey);
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "A pending voice submission is already being updated. Please retry.");
        } catch (RuntimeException ex) {
            deleteQuietly(newStorageKey);
            throw ex;
        }

        if (persisted == null) {
            deleteQuietly(newStorageKey);
            throw new BusinessException(
                    ErrorCode.INTERNAL_ERROR, "Failed to persist voice submission.");
        }

        deleteQuietly(persisted.oldStorageKey());

        Map<UUID, WordSummaryView> words = vocabularyEvents.findWordSummaries(Set.of(wordId));
        return toLearnerDto(persisted.saved(), words.get(wordId));
    }

    private PersistedResult upsertPendingSubmission(
            UUID userId,
            UUID wordId,
            String newStorageKey,
            String verifiedMime,
            long actualSize,
            int durationMs) {
        Instant now = Instant.now();
        VocabVoiceSubmission existingPending =
                repository
                        .findByUserIdAndWordIdAndStatus(userId, wordId, VoiceReviewStatus.PENDING)
                        .orElse(null);

        String oldStorageKey = null;
        VocabVoiceSubmission saved;
        if (existingPending != null) {
            oldStorageKey = existingPending.getStorageKey();
            existingPending.replacePendingRecording(
                    newStorageKey, verifiedMime, actualSize, durationMs, now);
            saved = repository.saveAndFlush(existingPending);
        } else {
            VocabVoiceSubmission created =
                    new VocabVoiceSubmission(
                            UUID.randomUUID(),
                            userId,
                            wordId,
                            newStorageKey,
                            verifiedMime,
                            actualSize,
                            durationMs,
                            now);
            saved = repository.saveAndFlush(created);
        }
        return new PersistedResult(saved, oldStorageKey);
    }

    private record PersistedResult(VocabVoiceSubmission saved, String oldStorageKey) {}

    @Override
    @Transactional(readOnly = true)
    public PageResponse<VoiceSubmissionDto> listMySubmissions(
            UUID userId, String statusRaw, UUID wordId, Pageable pageable) {
        VoiceReviewStatus status = parseFilterStatus(statusRaw);
        Page<VocabVoiceSubmission> page;
        if (wordId != null && status != null) {
            page =
                    repository.findByUserIdAndWordIdAndStatusOrderByCreatedAtDesc(
                            userId, wordId, status, pageable);
        } else if (wordId != null) {
            page = repository.findByUserIdAndWordIdOrderByCreatedAtDesc(userId, wordId, pageable);
        } else if (status != null) {
            page = repository.findByUserIdAndStatusOrderByCreatedAtDesc(userId, status, pageable);
        } else {
            page = repository.findByUserIdOrderByCreatedAtDesc(userId, pageable);
        }

        Set<UUID> wordIds =
                page.getContent().stream()
                        .map(VocabVoiceSubmission::getWordId)
                        .collect(Collectors.toSet());
        Map<UUID, WordSummaryView> words = vocabularyEvents.findWordSummaries(wordIds);
        return PageResponse.from(page, item -> toLearnerDto(item, words.get(item.getWordId())));
    }

    @Override
    @Transactional(readOnly = true)
    public VoiceAudioContent loadOwnedAudio(UUID userId, UUID submissionId) {
        VocabVoiceSubmission submission =
                repository
                        .findById(submissionId)
                        .filter(item -> item.getUserId().equals(userId))
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Voice submission not found."));
        return openAudioContent(submission);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<AdminVoiceSubmissionView> listAdminSubmissions(
            String statusRaw, String query, Pageable pageable) {
        VoiceReviewStatus status = parseFilterStatus(statusRaw);
        String cleanQuery = query != null && !query.isBlank() ? query.trim() : null;

        Set<UUID> matchedWordIds = Set.of();
        Set<UUID> matchedUserIds = Set.of();
        if (cleanQuery != null) {
            matchedWordIds = vocabularyEvents.searchWordIdsByLemma(cleanQuery);
            matchedUserIds =
                    identityEvents
                            .findUsers(cleanQuery, null, null, PageRequest.of(0, 100))
                            .items()
                            .stream()
                            .map(UserView::id)
                            .collect(Collectors.toSet());
            if (matchedWordIds.isEmpty() && matchedUserIds.isEmpty()) {
                return PageResponse.from(Page.empty(pageable), item -> null);
            }
        }

        Sort sort =
                status == VoiceReviewStatus.PENDING
                        ? Sort.by(Sort.Direction.ASC, "createdAt")
                        : Sort.by(Sort.Direction.DESC, "createdAt");
        Pageable sortedPageable =
                PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort);

        Page<VocabVoiceSubmission> page =
                repository.findAdminSubmissions(
                        status, matchedWordIds, matchedUserIds, cleanQuery != null, sortedPageable);
        return hydrateAdminPage(page);
    }

    @Override
    @Transactional
    public AdminVoiceSubmissionView reviewSubmission(
            UUID submissionId,
            UUID reviewerId,
            String decisionRaw,
            String feedbackNote,
            Instant expectedUpdatedAt) {
        VoiceReviewStatus decision = parseReviewDecision(decisionRaw);
        String cleanNote = sanitizeFeedbackNote(feedbackNote);

        VocabVoiceSubmission submission =
                repository
                        .findByIdForUpdate(submissionId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Voice submission not found."));

        if (expectedUpdatedAt == null || !expectedUpdatedAt.equals(submission.getUpdatedAt())) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Bài thu đã thay đổi. Hãy tải lại danh sách và nghe bản mới trước khi chấm.");
        }
        submission.grade(decision, cleanNote, reviewerId, Instant.now());
        VocabVoiceSubmission saved = repository.saveAndFlush(submission);

        Map<UUID, WordSummaryView> words =
                vocabularyEvents.findWordSummaries(Set.of(saved.getWordId()));
        Set<UUID> userIds = new HashSet<>();
        userIds.add(saved.getUserId());
        if (saved.getReviewedBy() != null) {
            userIds.add(saved.getReviewedBy());
        }
        Map<UUID, UserLabel> users = identityEvents.findUserLabels(userIds);
        return toAdminView(
                saved,
                words.get(saved.getWordId()),
                users.get(saved.getUserId()),
                saved.getReviewedBy() != null ? users.get(saved.getReviewedBy()) : null);
    }

    @Override
    @Transactional(readOnly = true)
    public VoiceAudioContent loadAdminAudio(UUID submissionId) {
        VocabVoiceSubmission submission =
                repository
                        .findById(submissionId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Voice submission not found."));
        return openAudioContent(submission);
    }

    private VoiceAudioContent openAudioContent(VocabVoiceSubmission submission) {
        if (!storage.isAvailable()) {
            throw new StorageDisabledException("Voice audio storage is currently unavailable.");
        }
        try (InputStream stream = storage.openStream(submission.getStorageKey())) {
            byte[] bytes = stream.readNBytes((int) MAX_AUDIO_BYTES + 1);
            if (bytes.length > MAX_AUDIO_BYTES) {
                throw new StorageException("Stored voice audio exceeds maximum allowed size.");
            }
            return new VoiceAudioContent(submission.getMimeType(), bytes.length, bytes);
        } catch (StorageObjectNotFoundException ex) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND, "Voice audio file not found.");
        } catch (IOException ex) {
            throw new StorageException("Failed to read voice audio stream.", ex);
        }
    }

    private PageResponse<AdminVoiceSubmissionView> hydrateAdminPage(
            Page<VocabVoiceSubmission> page) {
        List<VocabVoiceSubmission> items = page.getContent();
        if (items.isEmpty()) {
            return PageResponse.from(page, item -> null);
        }
        Set<UUID> wordIds =
                items.stream().map(VocabVoiceSubmission::getWordId).collect(Collectors.toSet());
        Set<UUID> userIds = new HashSet<>();
        for (VocabVoiceSubmission item : items) {
            userIds.add(item.getUserId());
            if (item.getReviewedBy() != null) {
                userIds.add(item.getReviewedBy());
            }
        }
        Map<UUID, WordSummaryView> words = vocabularyEvents.findWordSummaries(wordIds);
        Map<UUID, UserLabel> users = identityEvents.findUserLabels(userIds);

        return PageResponse.from(
                page,
                item ->
                        toAdminView(
                                item,
                                words.get(item.getWordId()),
                                users.get(item.getUserId()),
                                item.getReviewedBy() != null
                                        ? users.get(item.getReviewedBy())
                                        : null));
    }

    private VoiceSubmissionDto toLearnerDto(VocabVoiceSubmission item, WordSummaryView word) {
        return new VoiceSubmissionDto(
                item.getId(),
                item.getWordId(),
                word != null ? word.lemma() : null,
                word != null ? word.ipa() : null,
                word != null ? word.audioUrl() : null,
                "/api/v1/vocabulary/voice-submissions/" + item.getId() + "/audio",
                item.getMimeType(),
                item.getSizeBytes(),
                item.getDurationMs(),
                item.getStatus().name(),
                item.getFeedbackNote(),
                item.getReviewedAt(),
                item.getCreatedAt(),
                item.getUpdatedAt());
    }

    private AdminVoiceSubmissionView toAdminView(
            VocabVoiceSubmission item,
            WordSummaryView word,
            UserLabel learner,
            UserLabel reviewer) {
        return new AdminVoiceSubmissionView(
                item.getId(),
                item.getUserId(),
                learner != null ? learner.email() : null,
                learner != null ? learner.displayName() : null,
                item.getWordId(),
                word != null ? word.lemma() : null,
                word != null ? word.ipa() : null,
                word != null ? word.audioUrl() : null,
                "/api/v1/admin/voice-reviews/" + item.getId() + "/audio",
                item.getMimeType(),
                item.getSizeBytes(),
                item.getDurationMs(),
                item.getStatus().name(),
                item.getFeedbackNote(),
                item.getReviewedBy(),
                reviewer != null ? reviewer.email() : null,
                reviewer != null ? reviewer.displayName() : null,
                item.getReviewedAt(),
                item.getCreatedAt(),
                item.getUpdatedAt());
    }

    private void deleteQuietly(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            return;
        }
        try {
            storage.delete(storageKey);
        } catch (RuntimeException ex) {
            log.warn("Failed to delete superseded voice audio key={}", storageKey, ex);
        }
    }

    private static VoiceReviewStatus parseFilterStatus(String statusRaw) {
        if (statusRaw == null || statusRaw.isBlank() || "ALL".equalsIgnoreCase(statusRaw.trim())) {
            return null;
        }
        try {
            return VoiceReviewStatus.valueOf(statusRaw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Invalid voice submission status filter.");
        }
    }

    private static VoiceReviewStatus parseReviewDecision(String decisionRaw) {
        if (decisionRaw == null || decisionRaw.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Review decision is required.");
        }
        String normalized = decisionRaw.trim().toUpperCase(Locale.ROOT);
        if ("PASS".equals(normalized)) {
            return VoiceReviewStatus.PASS;
        }
        if ("NEEDS_PRACTICE".equals(normalized)) {
            return VoiceReviewStatus.NEEDS_PRACTICE;
        }
        throw new BusinessException(
                ErrorCode.VALIDATION_ERROR, "Review decision must be PASS or NEEDS_PRACTICE.");
    }

    private static String sanitizeFeedbackNote(String feedbackNote) {
        if (feedbackNote == null) {
            return null;
        }
        String trimmed = feedbackNote.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_FEEDBACK_LENGTH) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Feedback note must not exceed 500 characters.");
        }
        if (trimmed.indexOf('<') >= 0 || trimmed.indexOf('>') >= 0) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Feedback note must not contain HTML.");
        }
        return trimmed;
    }

    private static String normalizeMimeType(String rawContentType) {
        if (rawContentType == null || rawContentType.isBlank()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Audio content type is required.");
        }
        String base = rawContentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_MIME_TYPES.contains(base) && !"video/webm".equals(base)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Unsupported audio format: " + base);
        }
        return base;
    }

    private static byte[] readHeaderBytes(Path file, int maxBytes) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return in.readNBytes(maxBytes);
        }
    }

    private static String verifyAudioSignature(String mimeType, byte[] header) {
        if (header.length < 4) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Invalid audio file header.");
        }
        boolean isEbml =
                (header[0] & 0xFF) == 0x1A
                        && (header[1] & 0xFF) == 0x45
                        && (header[2] & 0xFF) == 0xDF
                        && (header[3] & 0xFF) == 0xA3;
        boolean isOgg =
                header[0] == 'O' && header[1] == 'g' && header[2] == 'g' && header[3] == 'S';
        boolean isMp4 =
                header.length >= 8
                        && header[4] == 'f'
                        && header[5] == 't'
                        && header[6] == 'y'
                        && header[7] == 'p';
        boolean isWav =
                header.length >= 12
                        && header[0] == 'R'
                        && header[1] == 'I'
                        && header[2] == 'F'
                        && header[3] == 'F'
                        && header[8] == 'W'
                        && header[9] == 'A'
                        && header[10] == 'V'
                        && header[11] == 'E';
        boolean isMp3 =
                (header[0] == 'I' && header[1] == 'D' && header[2] == '3')
                        || ((header[0] & 0xFF) == 0xFF && (header[1] & 0xE0) == 0xE0);

        if (("audio/webm".equals(mimeType) || "video/webm".equals(mimeType)) && isEbml) {
            return "audio/webm";
        }
        if ("audio/ogg".equals(mimeType) && isOgg) {
            return "audio/ogg";
        }
        if (("audio/mp4".equals(mimeType) || "audio/x-m4a".equals(mimeType)) && isMp4) {
            return mimeType;
        }
        if (("audio/wav".equals(mimeType) || "audio/x-wav".equals(mimeType)) && isWav) {
            return "audio/wav";
        }
        if ("audio/mpeg".equals(mimeType) && isMp3) {
            return "audio/mpeg";
        }
        throw new BusinessException(
                ErrorCode.VALIDATION_ERROR,
                "Uploaded audio content does not match declared MIME type.");
    }

    private static String extensionForMime(String mimeType) {
        return switch (mimeType) {
            case "audio/webm" -> "webm";
            case "audio/ogg" -> "ogg";
            case "audio/mp4", "audio/x-m4a" -> "m4a";
            case "audio/mpeg" -> "mp3";
            case "audio/wav", "audio/x-wav" -> "wav";
            default -> "bin";
        };
    }
}
