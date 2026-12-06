package com.masterenglish.api.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;

@Configuration
public class AsyncExecutorConfiguration {

    @Bean(name = "applicationVirtualExecutor")
    public TaskExecutor applicationVirtualExecutor(
            @Value("${app.async.concurrency-limit:16}") int concurrencyLimit) {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("me-vt-");
        executor.setVirtualThreads(true);
        executor.setConcurrencyLimit(Math.max(1, concurrencyLimit));
        executor.setTaskTerminationTimeout(10_000L);
        return executor;
    }
}
