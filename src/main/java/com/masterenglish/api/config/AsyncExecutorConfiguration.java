package com.masterenglish.api.config;

import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class AsyncExecutorConfiguration {

    @Bean(name = "applicationVirtualExecutor")
    public TaskExecutor applicationVirtualExecutor(
            @Value("${app.async.concurrency-limit:16}") int concurrencyLimit) {
        int maxPool = Math.max(8, concurrencyLimit);
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("me-async-");
        executor.setCorePoolSize(Math.max(4, maxPool / 2));
        executor.setMaxPoolSize(maxPool);
        executor.setQueueCapacity(200);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }
}
