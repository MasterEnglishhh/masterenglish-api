package com.masterenglish.api.infrastructure.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.masterenglish.api.infrastructure.events.repository.DeadLetterPublicationRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.events.CompletedEventPublications;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;

class EventPublicationMaintenanceTests {

    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-11-28T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void resubmissionOptions() {
        ResubmissionOptions options = EventPublicationMaintenance.RESUBMISSION;
        assertThat(options.getBatchSize()).isEqualTo(20);
        assertThat(options.getMaxInFlight()).isEqualTo(10);
        assertThat(options.getMinAge()).isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void purgeUsesSevenDays() {
        FailedEventPublications failed = mock(FailedEventPublications.class);
        CompletedEventPublications completed = mock(CompletedEventPublications.class);
        DeadLetterPublicationRepository deadLetters = deadLetters();
        new EventPublicationMaintenance(failed, completed, deadLetters, FIXED_CLOCK)
                .purgeCompleted();
        verify(completed).deletePublicationsOlderThan(Duration.ofDays(7));
        verify(deadLetters).deleteMovedBefore(FIXED_CLOCK.instant().minus(Duration.ofDays(90)));
    }

    @Test
    void movesExhaustedRowsBeforeResubmitting() {
        FailedEventPublications failed = mock(FailedEventPublications.class);
        DeadLetterPublicationRepository deadLetters = deadLetters();

        new EventPublicationMaintenance(
                        failed, mock(CompletedEventPublications.class), deadLetters, FIXED_CLOCK)
                .resubmitFailed();

        var order = inOrder(deadLetters, failed);
        order.verify(deadLetters).moveExhausted(10);
        order.verify(failed).resubmit(EventPublicationMaintenance.RESUBMISSION);
    }

    private static DeadLetterPublicationRepository deadLetters() {
        return mock(DeadLetterPublicationRepository.class);
    }
}
