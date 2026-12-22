package com.flashforge.shared.time;

import java.time.Instant;
import java.time.OffsetDateTime;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The PostgreSQL clock, the time source for state decisions (ADR-009). */
@Component
public class DatabaseClock {

    private final JdbcClient jdbcClient;

    public DatabaseClock(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** {@code clock_timestamp()}: the current time, not the start of the transaction. */
    public Instant now() {
        return jdbcClient.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single().toInstant();
    }
}
