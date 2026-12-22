package com.flashforge.reservation.application;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ReservationProperties.class, ReservationExpiryProperties.class})
class ReservationConfiguration {
}
