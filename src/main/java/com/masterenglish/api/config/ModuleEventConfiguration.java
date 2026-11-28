package com.masterenglish.api.config;

import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** Bounded executor for asynchronous module listeners, so they never take most of the JDBC pool. */
@Configuration
@EnableScheduling
public class ModuleEventConfiguration implements AsyncConfigurer {

    private static final Logger LOG = LoggerFactory.getLogger(ModuleEventConfiguration.class);

    @Bean
    public ThreadPoolTaskExecutor moduleEventExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(100);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("module-event-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        // The publication stays incomplete; the staleness monitor fails it and the maintenance job
        // resubmits it.
        executor.setRejectedExecutionHandler(
                (task, pool) ->
                        LOG.warn(
                                "Module event queue is full; the publication will be resubmitted."));
        return executor;
    }

    @Override
    public Executor getAsyncExecutor() {
        return moduleEventExecutor(); // proxied @Configuration: returns the singleton bean
    }

    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return (error, method, params) ->
                LOG.warn(
                        "Asynchronous listener {} failed; its publication is marked FAILED.",
                        method.getName(),
                        error);
    }
}
