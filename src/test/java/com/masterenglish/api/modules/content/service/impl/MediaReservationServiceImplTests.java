package com.masterenglish.api.modules.content.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.modules.content.dto.request.ReserveMediaUploadRequest;
import com.masterenglish.api.modules.content.repository.ContentSourceRepository;
import com.masterenglish.api.modules.content.repository.MediaAssetRepository;
import com.masterenglish.api.modules.content.repository.MediaUploadGrantRepository;
import com.masterenglish.api.modules.content.repository.StorageAllocationRepository;
import com.masterenglish.api.modules.content.repository.StoragePoolRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MediaReservationServiceImplTests {
    private final MediaAssetRepository assets = mock(MediaAssetRepository.class);
    private final MediaUploadGrantRepository grants = mock(MediaUploadGrantRepository.class);
    private final StoragePoolRepository pools = mock(StoragePoolRepository.class);
    private final StorageAllocationRepository allocations = mock(StorageAllocationRepository.class);
    private final IdentityEvents identity = mock(IdentityEvents.class);
    private final UUID actorId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-12-06T00:00:00Z");
    private final ReserveMediaUploadRequest request =
            new ReserveMediaUploadRequest("image.png", "image/png", 1024L, null);

    @ParameterizedTest
    @CsvSource({"100,100", "250,250", "0,100", "-1,100"})
    void hourlyBoundaryRejectsAtConfiguredLimit(int configured, int effective) {
        when(grants.countRequestsSinceForActor(eq(actorId), any(Instant.class)))
                .thenReturn((long) effective);

        assertThatThrownBy(() -> service(configured).reserveContentUpload(actorId, request))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error -> {
                            assertThat(error.getErrorCode()).isEqualTo(ErrorCode.RATE_LIMITED);
                            assertThat(error.getMessage()).contains("(" + effective + ")");
                        });

        verifyNoInteractions(pools, assets, allocations);
    }

    @ParameterizedTest
    @CsvSource({"100,99", "250,249", "0,99", "-1,99"})
    void allowsReservationBelowEffectiveLimit(int configured, long previousRequests) {
        when(grants.countRequestsSinceForActor(eq(actorId), any(Instant.class)))
                .thenReturn(previousRequests);
        StoragePoolRepository.PoolQuotaRow quota = mock(StoragePoolRepository.PoolQuotaRow.class);
        when(quota.getQuotaBytes()).thenReturn(10_000L);
        when(quota.getReservedBytes()).thenReturn(0L);
        when(quota.getUsedBytes()).thenReturn(0L);
        when(pools.lockAndFetchPoolsForUpdate(any())).thenReturn(List.of(quota, quota));

        var result = service(configured).reserveContentUpload(actorId, request);

        assertThat(result.status()).isEqualTo("PENDING");
        assertThat(result.expiresAt()).isEqualTo(now.plusSeconds(600));
        verify(identity).verifyContentAdmin(actorId);
        verify(grants).countRequestsSinceForActor(actorId, now.minusSeconds(3600));
        verify(assets).saveAndFlush(any());
        verify(grants).saveAndFlush(any());
    }

    @Test
    void increasingHourlyLimitDoesNotIncreaseOpenRequestLimit() {
        when(grants.countOpenRequestsForActor(actorId, now)).thenReturn(3L);

        assertThatThrownBy(() -> service(1000).reserveContentUpload(actorId, request))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        verifyNoInteractions(pools, assets, allocations);
    }

    private MediaReservationServiceImpl service(int hourlyLimit) {
        return new MediaReservationServiceImpl(
                assets,
                grants,
                pools,
                allocations,
                mock(ContentSourceRepository.class),
                identity,
                Clock.fixed(now, ZoneOffset.UTC),
                "test-bucket",
                hourlyLimit);
    }
}
