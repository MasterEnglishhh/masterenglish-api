package com.masterenglish.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

class ModuleEventConfigurationTests {

    @Test
    void executorIsBounded() {
        // A real context is needed: only the proxied @Configuration returns the singleton bean.
        try (var context = new AnnotationConfigApplicationContext(ModuleEventConfiguration.class)) {
            ModuleEventConfiguration config = context.getBean(ModuleEventConfiguration.class);
            ThreadPoolTaskExecutor executor = context.getBean(ThreadPoolTaskExecutor.class);
            assertThat(executor.getCorePoolSize()).isEqualTo(1);
            assertThat(executor.getMaxPoolSize()).isEqualTo(2);
            assertThat(executor.getThreadPoolExecutor().getQueue().remainingCapacity())
                    .isEqualTo(100);
            assertThat(executor.getThreadNamePrefix()).isEqualTo("module-event-");
            assertThat(config.getAsyncExecutor()).isSameAs(executor);
        }
    }

    @Test
    void rejectionDoesNotThrow() throws Exception {
        ThreadPoolTaskExecutor executor = new ModuleEventConfiguration().moduleEventExecutor();
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.initialize();
        CountDownLatch release = new CountDownLatch(1);
        try {
            // 2 running threads + 100 queued fill the pool; the next tasks must be dropped
            // silently.
            for (int i = 0; i < 110; i++) {
                assertThatCode(
                                () ->
                                        executor.execute(
                                                () -> {
                                                    try {
                                                        release.await(10, TimeUnit.SECONDS);
                                                    } catch (InterruptedException e) {
                                                        Thread.currentThread().interrupt();
                                                    }
                                                }))
                        .doesNotThrowAnyException();
            }
        } finally {
            release.countDown();
            executor.shutdown();
        }
    }
}
