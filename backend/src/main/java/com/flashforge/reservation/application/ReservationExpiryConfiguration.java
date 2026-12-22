package com.flashforge.reservation.application;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;

import com.flashforge.shared.worker.PeriodicWorker;

/** Schedules the expiry worker on the worker scheduler ({@code Architecture.md} §9.5: every 1 s by default). */
@Configuration(proxyBeanMethods = false)
class ReservationExpiryConfiguration {

    @Bean
    PeriodicWorker reservationExpirySchedule(@Qualifier("workerTaskScheduler") TaskScheduler workerTaskScheduler,
            ReservationExpiryWorker worker, ReservationExpiryProperties properties) {
        return new PeriodicWorker("reservation-expiry", workerTaskScheduler, worker::runOnce, properties.interval(),
                properties.enabled());
    }
}
