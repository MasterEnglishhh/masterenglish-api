package com.masterenglish.api.modules.content.service;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.events.ContentEvents;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

public interface ImportJobService {

    default ContentEvents.CreateImportJobResult createWordCsvImportJob(
            UUID actorId,
            UUID requestId,
            String namespace,
            String originalFilename,
            byte[] fileBytes) {
        return createWordCsvImportJob(
                actorId, requestId, namespace, originalFilename, fileBytes, null);
    }

    ContentEvents.CreateImportJobResult createWordCsvImportJob(
            UUID actorId,
            UUID requestId,
            String namespace,
            String originalFilename,
            byte[] fileBytes,
            UUID defaultSourceId);

    default ContentEvents.CreateImportJobResult createQuestionBankJsonImportJob(
            UUID actorId,
            UUID requestId,
            String namespace,
            String originalFilename,
            byte[] fileBytes) {
        return createQuestionBankJsonImportJob(
                actorId, requestId, namespace, originalFilename, fileBytes, null);
    }

    default ContentEvents.CreateImportJobResult createQuestionBankJsonImportJob(
            UUID actorId,
            UUID requestId,
            String namespace,
            String originalFilename,
            byte[] fileBytes,
            UUID defaultSourceId) {
        return createQuestionBankJsonImportJob(
                actorId, requestId, namespace, originalFilename, fileBytes, defaultSourceId, null);
    }

    ContentEvents.CreateImportJobResult createQuestionBankJsonImportJob(
            UUID actorId,
            UUID requestId,
            String namespace,
            String originalFilename,
            byte[] fileBytes,
            UUID defaultSourceId,
            UUID defaultTopicId);

    PageResponse<ContentEvents.ImportJobView> findJobs(UUID actorId, Pageable pageable);

    ContentEvents.ImportJobView getJob(UUID actorId, UUID jobId);

    PageResponse<ContentEvents.ImportJobRowView> getJobRows(
            UUID actorId, UUID jobId, String status, Pageable pageable);

    ContentEvents.ConfirmImportJobResult confirmJob(UUID actorId, UUID jobId);
}
