package com.consultai.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/**
 * Configures asynchronous worker pool for Git clone/pull and project overview analysis.
 */
@Configuration
@EnableAsync
public class AsyncConfig {

    @Bean(name = "projectTaskExecutor")
    public Executor projectTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(50);
        executor.setThreadNamePrefix("project-worker-");
        executor.initialize();
        return executor;
    }

    @Bean(name = "consultStreamExecutor")
    public Executor consultStreamExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(64);
        executor.setThreadNamePrefix("consult-stream-");
        executor.initialize();
        return executor;
    }
}
