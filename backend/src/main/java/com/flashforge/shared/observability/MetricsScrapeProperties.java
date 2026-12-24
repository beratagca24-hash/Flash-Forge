package com.flashforge.shared.observability;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code flashforge.metrics.scrape.*}: the listener on which Prometheus scrapes {@code /actuator/prometheus} without
 * a session (OPS-003, ADR-013). Checked when the properties are bound.
 *
 * @param enabled whether the listener is opened at all
 * @param port its TCP port, never the application's port; {@code 0} picks a free one (tests). Default 8081
 * @param address the interface it binds to. Default {@code 127.0.0.1}, so a local run is not reachable from the
 *     network; the container sets {@code 0.0.0.0} and Docker Compose does not publish the port to the host, so only
 *     containers on the Compose network (Prometheus) reach it
 */
@ConfigurationProperties("flashforge.metrics.scrape")
public record MetricsScrapeProperties(@DefaultValue("true") boolean enabled, @DefaultValue("8081") int port,
        @DefaultValue("127.0.0.1") String address) {

    public MetricsScrapeProperties {
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("flashforge.metrics.scrape.port must be 0-65535, was " + port);
        }
        if (address == null || address.isBlank()) {
            throw new IllegalArgumentException("flashforge.metrics.scrape.address must not be blank");
        }
    }
}
