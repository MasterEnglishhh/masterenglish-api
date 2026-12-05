package com.masterenglish.api.modules.content.service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

public interface VocabularyEnrichmentService {

    enum EntryStatus {
        READY_TO_UPDATE,
        ALREADY_COMPLETE,
        UPDATED,
        MISSING_KEY,
        DUPLICATE_KEY,
        LEMMA_MISMATCH,
        DRAFT_CONFLICT,
        INVALID_SENSE,
        INVALID_SOURCE,
        INVALID_AUDIO,
        FAILED
    }

    record EntryReport(
            String externalKey,
            String lemma,
            EntryStatus status,
            UUID wordId,
            UUID oldRevisionId,
            UUID newRevisionId,
            UUID audioMediaId,
            String audioSha256,
            String detail) {}

    record RunReport(
            String mode,
            String targetDb,
            String targetBucket,
            String namespace,
            int totalEntries,
            int actionCount,
            int alreadyCompleteCount,
            int issueCount,
            List<EntryReport> entries) {}

    RunReport dryRun(Path manifestPath) throws IOException;

    RunReport apply(Path manifestPath, String actorEmail, String reviewerEmail) throws IOException;
}
