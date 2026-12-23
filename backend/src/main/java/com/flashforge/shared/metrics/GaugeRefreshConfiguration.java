package com.flashforge.shared.metrics;

import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;

import com.flashforge.shared.worker.PeriodicWorker;

/** Schedules the refresh of the database-backed gauges on the worker scheduler (every 15 s by default). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GaugeRefreshProperties.class)
class GaugeRefreshConfiguration {

    @Bean
    GaugeRefreshWorker gaugeRefreshWorker(List<DatabaseGauges> gauges) {
        return new GaugeRefreshWorker(gauges);
    }

    @Bean
    PeriodicWorker gaugeRefreshSchedule(@Qualifier("workerTaskScheduler") TaskScheduler workerTaskScheduler,
            GaugeRefreshWorker worker, GaugeRefreshProperties properties) {
        return new PeriodicWorker("gauge-refresh", workerTaskScheduler, worker::runOnce, properties.interval(),
                properties.enabled());
    }
}
