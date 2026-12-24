package com.flashforge.shared.observability;

import java.io.IOException;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The Prometheus scrape listener (OPS-003, ADR-013): a second connector on {@code flashforge.metrics.scrape.port}
 * that answers {@code GET /actuator/prometheus} and {@code 404} to everything else, before any other filter, so the
 * API, the session and the other actuator endpoints are not reachable through it. The security chain lets the scrape
 * through without a session ({@code SecurityConfiguration}).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MetricsScrapeProperties.class)
class MetricsScrapeConfiguration {

    @Bean
    MetricsScrapeListener metricsScrapeListener(MetricsScrapeProperties properties) {
        return new MetricsScrapeListener(properties);
    }

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> metricsScrapeConnector(MetricsScrapeListener listener) {
        return listener::addTo;
    }

    @Bean
    FilterRegistrationBean<OncePerRequestFilter> metricsScrapeOnlyFilter(MetricsScrapeListener listener) {
        FilterRegistrationBean<OncePerRequestFilter> registration =
                new FilterRegistrationBean<>(new ScrapeOnlyFilter(listener));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    /** On the scrape listener, everything but the scrape is "not found", with no body and no session. */
    private static final class ScrapeOnlyFilter extends OncePerRequestFilter {

        private final MetricsScrapeListener listener;

        ScrapeOnlyFilter(MetricsScrapeListener listener) {
            this.listener = listener;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                FilterChain filterChain) throws ServletException, IOException {
            if (listener.isOnListener(request) && !listener.isScrape(request)) {
                response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            filterChain.doFilter(request, response);
        }
    }
}
