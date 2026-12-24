package com.flashforge.shared.observability;

import org.apache.catalina.connector.Connector;
import org.springframework.boot.tomcat.TomcatWebServerFactory;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The second Tomcat connector that serves only {@code GET /actuator/prometheus}, without a session (OPS-003,
 * ADR-013). The application's own port keeps its rules unchanged: there the same endpoint needs an {@code ADMIN}
 * session like every actuator path but health.
 *
 * <p>A request belongs to this listener when it arrived on its socket ({@link HttpServletRequest#getLocalPort()}),
 * which a client cannot forge with headers. Security rests on the network: the port is bound to loopback by default
 * and never published by Docker Compose.
 */
public final class MetricsScrapeListener {

    /** The only path served on the listener. */
    public static final String PROMETHEUS_PATH = "/actuator/prometheus";

    /** The listener only answers scrapes; a few threads are enough and bound its cost. */
    private static final String MAX_THREADS = "4";

    private final MetricsScrapeProperties properties;
    private volatile Connector connector;

    MetricsScrapeListener(MetricsScrapeProperties properties) {
        this.properties = properties;
    }

    /** Adds the connector to the web server, if the listener is enabled. */
    void addTo(TomcatWebServerFactory factory) {
        if (!properties.enabled()) {
            return;
        }
        Connector scrape = new Connector(TomcatWebServerFactory.DEFAULT_PROTOCOL);
        scrape.setPort(properties.port());
        scrape.setProperty("address", properties.address());
        scrape.setProperty("maxThreads", MAX_THREADS);
        factory.addAdditionalConnectors(scrape);
        this.connector = scrape;
    }

    /** Whether the request arrived on the scrape listener. */
    public boolean isOnListener(HttpServletRequest request) {
        Connector scrape = connector;
        return scrape != null && scrape.getLocalPort() > 0 && request.getLocalPort() == scrape.getLocalPort();
    }

    /**
     * Whether the request is a scrape: {@code GET /actuator/prometheus} on the scrape listener. The path is checked
     * first, so the synthetic requests of Spring Security's privilege evaluator (which has no socket) for other paths
     * never ask for a local port.
     */
    public boolean isScrape(HttpServletRequest request) {
        return "GET".equals(request.getMethod()) && PROMETHEUS_PATH.equals(request.getRequestURI())
                && isOnListener(request);
    }

    /**
     * The port the listener is bound to once the server has started (useful when the configured port is 0);
     * {@code -1} if it is disabled or not started.
     */
    public int localPort() {
        Connector scrape = connector;
        return scrape == null ? -1 : scrape.getLocalPort();
    }
}
