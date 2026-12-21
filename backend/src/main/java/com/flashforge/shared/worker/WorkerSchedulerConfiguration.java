package com.flashforge.shared.worker;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * The scheduler that runs every background worker: 4 threads (ADR-010 §4).
 *
 * <p>It is not injected by type, so that Spring Boot still provides its own application task executor and
 * general asynchronous work never lands on a worker thread. Workers ask for it by name.
 */
@Configuration(proxyBeanMethods = false)
class WorkerSchedulerConfiguration {

    static final int THREADS = 4;

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler workerTaskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(THREADS);
        scheduler.setThreadFactory(WorkerThreads.factory("flashforge-worker-"));
        return scheduler;
    }
}
