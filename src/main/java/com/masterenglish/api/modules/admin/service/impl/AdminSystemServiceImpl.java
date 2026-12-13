package com.masterenglish.api.modules.admin.service.impl;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.AiTutorEvents;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.AuditEntry;
import com.masterenglish.api.config.R2Properties;
import com.masterenglish.api.modules.admin.dto.response.AiQuotaMetricDto;
import com.masterenglish.api.modules.admin.dto.response.AuditLogEntryDto;
import com.masterenglish.api.modules.admin.dto.response.FeatureFlagDto;
import com.masterenglish.api.modules.admin.dto.response.StorageQuotaDto;
import com.masterenglish.api.modules.admin.entity.FeatureFlag;
import com.masterenglish.api.modules.admin.repository.FeatureFlagRepository;
import com.masterenglish.api.modules.admin.service.AdminSystemService;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminSystemServiceImpl implements AdminSystemService {

    private static final long DEFAULT_MAX_STORAGE_BYTES = 10L * 1024 * 1024 * 1024; // 10 GiB

    private final AiTutorEvents ai;
    private final FeatureFlagRepository flagRepository;
    private final ContentEvents content;
    private final org.springframework.beans.factory.ObjectProvider<R2Properties>
            r2PropertiesProvider;

    public AdminSystemServiceImpl(
            FeatureFlagRepository flagRepository,
            ContentEvents content,
            org.springframework.beans.factory.ObjectProvider<R2Properties> r2PropertiesProvider,
            AiTutorEvents ai) {
        this.flagRepository =
                Objects.requireNonNull(flagRepository, "flagRepository must not be null");
        this.content = Objects.requireNonNull(content, "content must not be null");
        this.r2PropertiesProvider = r2PropertiesProvider;
        this.ai = ai;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<AuditLogEntryDto> findAuditLogs(
            String search, String entityType, Pageable pageable) {
        return content.findAuditLogs(search, entityType, pageable)
                .map(AdminSystemServiceImpl::auditDto);
    }

    @Override
    @Transactional(readOnly = true)
    public List<FeatureFlagDto> getFeatureFlags() {
        return flagRepository.findAllByOrderByCategoryAscKeyAsc().stream()
                .map(AdminSystemServiceImpl::featureFlag)
                .toList();
    }

    @Override
    @Transactional
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public FeatureFlagDto updateFeatureFlag(String key, boolean enabled, UUID actorId) {
        FeatureFlag flag =
                flagRepository
                        .findById(key)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Feature flag not found: " + key));

        if (isControllable(key)) {
            flag.updateState(enabled, actorId);
            flagRepository.save(flag);
            content.recordAuditLog(
                    actorId,
                    "UPDATE_FEATURE_FLAG",
                    "FEATURE_FLAG",
                    null,
                    "{\"key\":\"ai_tutor_chat\",\"enabled\":" + enabled + "}",
                    "Cấu hình AI Tutor");
            return featureFlag(flag);
        }
        throw new BusinessException(
                ErrorCode.CONFLICT,
                "Chưa hỗ trợ điều khiển tính năng; trạng thái lưu chưa phản ánh hoạt động thực tế");
    }

    @Override
    @Transactional(readOnly = true)
    public StorageQuotaDto getStorageQuota() {
        long usedBytes = content.getStorageReadyBytes();
        long fileCount = content.getStorageReadyCount();
        long configuredQuota = content.getStorageQuotaBytes();
        long maxBytes = configuredQuota > 0 ? configuredQuota : DEFAULT_MAX_STORAGE_BYTES;

        double percent = maxBytes > 0 ? (double) usedBytes / maxBytes * 100.0 : 0.0;
        String usedFormatted = formatBytes(usedBytes);
        String limitFormatted = formatBytes(maxBytes);
        R2Properties r2Props = r2PropertiesProvider.getIfAvailable();
        String bucket =
                r2Props != null && r2Props.bucket() != null
                        ? r2Props.bucket()
                        : "masterenglish-media-r2";

        return new StorageQuotaDto(
                bucket,
                usedBytes,
                maxBytes,
                usedFormatted,
                limitFormatted,
                Math.round(percent * 10.0) / 10.0,
                fileCount);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AiQuotaMetricDto> getAiQuotaMetrics() {
        return ai.metrics().stream()
                .map(
                        m ->
                                new AiQuotaMetricDto(
                                        m.provider(),
                                        m.model(),
                                        m.tokens(),
                                        m.limit(),
                                        m.limit() == 0 ? 0 : 100.0 * m.tokens() / m.limit(),
                                        m.resetHours()))
                .toList();
    }

    @Override
    public AiTutorEvents.Configuration aiConfiguration() {
        return ai.configuration();
    }

    @Override
    public AiTutorEvents.Policy quotaPolicy(AiTutorEvents.Policy update, UUID actor) {
        return ai.policy(update, actor);
    }

    @org.springframework.context.event.EventListener
    public void flagQuery(AiTutorEvents.FlagQuery event) {
        boolean enabled =
                event.lock()
                        ? flagRepository.lockTutorFlag()
                        : flagRepository
                                .findById("ai_tutor_chat")
                                .map(FeatureFlag::isEnabled)
                                .orElse(false);
        event.reply().complete(enabled);
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        int exp = (int) (Math.log(bytes) / Math.log(1024));
        char unit = "KMGTPE".charAt(exp - 1);
        return String.format("%.1f %sB", bytes / Math.pow(1024, exp), unit);
    }

    /** Chỉ cờ có tác dụng thật lúc chạy mới cho bật tắt. */
    private static boolean isControllable(String key) {
        return "ai_tutor_chat".equals(key);
    }

    private static FeatureFlagDto featureFlag(FeatureFlag flag) {
        return new FeatureFlagDto(
                flag.getKey(),
                flag.getName(),
                flag.getDescription(),
                flag.isEnabled(),
                flag.getCategory(),
                flag.getUpdatedAt(),
                isControllable(flag.getKey()));
    }

    private static AuditLogEntryDto auditDto(AuditEntry view) {
        return new AuditLogEntryDto(
                view.id(),
                view.actorEmail(),
                view.action(),
                view.entityType(),
                view.entityId(),
                view.details(),
                view.ipAddress(),
                view.timestamp(),
                view.severity());
    }
}
