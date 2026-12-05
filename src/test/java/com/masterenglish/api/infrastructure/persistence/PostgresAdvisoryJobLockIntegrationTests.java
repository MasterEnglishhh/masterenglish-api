package com.masterenglish.api.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.scheduling.DistributedJobLock;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class PostgresAdvisoryJobLockIntegrationTests {

    @Autowired private DistributedJobLock distributedJobLock;

    @Test
    void runIfAcquired_acquiresAndRunsOnPostgreSql() {
        AtomicBoolean executed = new AtomicBoolean(false);
        boolean acquired =
                distributedJobLock.runIfAcquired("integration-test-lock", () -> executed.set(true));

        assertThat(acquired).isTrue();
        assertThat(executed).isTrue();
    }
}
