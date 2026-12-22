package com.flashforge.paymentsimulator;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.flashforge.payment.application.PaymentProperties;

/**
 * The payment simulator and the core's gateway to it (PAY-001). The simulator gets a {@link JdbcClient} of its own
 * on the simulator pool; that client is deliberately not a bean, so the application's {@code JdbcClient} (and its
 * transactions) stay on the core pools and the simulator never joins them. In the {@code test} profile the gateway
 * is wrapped by the chaos decorator, which is then the primary {@link com.flashforge.payment.application.PaymentGateway}.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PaymentSimulatorProperties.class)
class PaymentSimulatorConfiguration {

    @Bean
    PaymentSimulator paymentSimulator(@Qualifier("simulatorDataSource") DataSource simulatorDataSource,
            PaymentSimulatorProperties properties) {
        return new PaymentSimulator(JdbcClient.create(simulatorDataSource), properties.defaultScenario(),
                properties.defaultFailureCode());
    }

    @Bean(destroyMethod = "close")
    SimulatorPaymentGateway simulatorPaymentGateway(PaymentSimulator simulator,
            PaymentSimulatorProperties properties, PaymentProperties paymentProperties) {
        return new SimulatorPaymentGateway(simulator, paymentProperties.gateway().timeout(), properties.latency(),
                properties.clientThreads(), properties.clientQueueCapacity());
    }

    @Bean
    @Primary
    @Profile("test")
    ChaosPaymentGateway chaosPaymentGateway(SimulatorPaymentGateway simulatorPaymentGateway) {
        return new ChaosPaymentGateway(simulatorPaymentGateway);
    }
}
