package com.flashforge.shared.idempotency;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;

import com.flashforge.shared.worker.PeriodicWorker;

/** Schedules the idempotency cleanup on the worker scheduler ({@code Architecture.md} §9.5: every 5 minutes). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IdempotencyCleanupProperties.class)
class IdempotencyCleanupConfiguration {

    @Bean
    PeriodicWorker idempotencyCleanupSchedule(@Qualifier("workerTaskScheduler") TaskScheduler workerTaskScheduler,
            IdempotencyCleanupWorker worker, IdempotencyCleanupProperties properties) {
        return new PeriodicWorker("idempotency-cleanup", workerTaskScheduler, worker::runOnce,
                properties.interval(), properties.enabled());
    }
}
