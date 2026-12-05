package com.masterenglish.api.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;

@Configuration
public class AsyncExecutorConfiguration {

    @Bean(name = "applicationVirtualExecutor")
    public TaskExecutor applicationVirtualExecutor() {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("me-vt-");
        executor.setVirtualThreads(true);
        executor.setTaskTerminationTimeout(10_000L);
        return executor;
    }
}
