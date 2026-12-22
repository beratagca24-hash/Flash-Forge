package com.flashforge.payment.application;

import java.util.concurrent.ThreadLocalRandom;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The payment settings ({@code flashforge.payment.*}) and the reconciliation schedule. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PaymentProperties.class)
class PaymentConfiguration {

    @Bean
    ReconciliationSchedule reconciliationSchedule(PaymentProperties properties) {
        return new ReconciliationSchedule(properties.reconciliation(), () -> ThreadLocalRandom.current().nextDouble());
    }
}
