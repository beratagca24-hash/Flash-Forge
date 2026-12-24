package com.flashforge.outbox.infrastructure;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * JDBC access to {@code outbox_events} (ADR-011: JDBC only). Joins the caller's transaction; outside one, each
 * statement commits on its own.
 *
 * <p>Clock rules (ADR-009): the claim selects with {@code statement_timestamp()}; every written time and every
 * decision on the claimed row uses {@code clock_timestamp()}. Every write after the claim carries the lease token
 * ({@code AND locked_by = :token}, ADR-010 §2): after another claim it changes no row, and the caller treats the
 * lease as lost. {@code updated_at} has no trigger on this table and is set by every statement.
 */
@Repository
public class OutboxEventRepository {

    private final JdbcClient jdbcClient;

    public OutboxEventRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Inserts a {@code PENDING} event, due at once on the database clock ({@code next_attempt_at =
     * clock_timestamp()}, ADR-009). {@code attempt_count}, the lease columns and {@code processed_at} keep their
     * initial values (0 and {@code NULL}).
     *
     * @param payloadJson a JSON object
     * @param correlationId the correlation ID of the unit of work, {@code null} if there is none
     */
    public void insertPending(UUID id, String aggregateType, UUID aggregateId, String eventType, int schemaVersion,
            String payloadJson, String correlationId) {
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   correlation_id, status, next_attempt_at)
                        VALUES (:id, :aggregateType, :aggregateId, :eventType, :schemaVersion, CAST(:payload AS jsonb),
                                :correlationId, 'PENDING', clock_timestamp())
                        """)
                .param("id", id)
                .param("aggregateType", aggregateType)
                .param("aggregateId", aggregateId)
                .param("eventType", eventType)
                .param("schemaVersion", schemaVersion)
                .param("payload", payloadJson)
                .param("correlationId", correlationId)
                .update();
    }

    /**
     * The claim of {@code Architecture.md} §6.8 (ADR-010 §2): one statement that takes exactly one event — the
     * earliest due {@code PENDING} or {@code RETRY_SCHEDULED} event, or a {@code PROCESSING} event whose lease has
     * expired (crash recovery) — and leases it: {@code PROCESSING}, the new token, {@code locked_at} and
     * {@code locked_until} on the database clock, {@code attempt_count + 1}. {@code SKIP LOCKED} passes over an event
     * that another claim or completion holds at this moment, so concurrent claims never take the same event.
     *
     * <p>The leading {@code status IN ('PENDING', 'RETRY_SCHEDULED', 'PROCESSING')} is implied by the OR that follows
     * and changes no result. It is there for the planner (DB-011, {@code DatabaseDesign.md} §4.1): PostgreSQL cannot
     * prove from the OR alone that the predicate of {@code ix_outbox_events_claimable} holds, and without that index
     * it reads and sorts every due event for each claim instead of stopping at the first one in
     * {@code next_attempt_at} order.
     *
     * @param eventTypes the {@code event_type} values that may be claimed; not empty
     * @param token the new lease token, unique for this claim
     * @return the claimed event, or empty if none is due
     */
    public Optional<ClaimedRow> claimNext(Collection<String> eventTypes, String token, Duration lease) {
        if (eventTypes.isEmpty()) {
            throw new IllegalArgumentException("eventTypes must not be empty");
        }
        return jdbcClient.sql("""
                        UPDATE outbox_events
                           SET status = 'PROCESSING', locked_by = :token, locked_at = clock_timestamp(),
                               locked_until = clock_timestamp() + :leaseMillis * interval '1 millisecond',
                               attempt_count = attempt_count + 1, updated_at = clock_timestamp()
                         WHERE id = (SELECT id FROM outbox_events
                                      WHERE status IN ('PENDING', 'RETRY_SCHEDULED', 'PROCESSING')
                                        AND ((status IN ('PENDING', 'RETRY_SCHEDULED')
                                              AND next_attempt_at <= statement_timestamp())
                                          OR (status = 'PROCESSING' AND locked_until < statement_timestamp()))
                                        AND event_type IN (:eventTypes)
                                      ORDER BY next_attempt_at
                                      LIMIT 1
                                      FOR UPDATE SKIP LOCKED)
                        RETURNING id, event_type, aggregate_id, schema_version, payload::text AS payload, correlation_id,
                                  attempt_count, locked_by
                        """)
                .param("token", token)
                .param("leaseMillis", lease.toMillis())
                .param("eventTypes", eventTypes)
                .query((rs, rowNum) -> new ClaimedRow(rs.getObject("id", UUID.class), rs.getString("event_type"),
                        rs.getObject("aggregate_id", UUID.class), rs.getInt("schema_version"), rs.getString("payload"),
                        rs.getString("correlation_id"), rs.getInt("attempt_count"), rs.getString("locked_by")))
                .optional();
    }

    /**
     * Completion (§6.8): {@code PROCESSED} with {@code processed_at}, the lease cleared, only while the token still
     * owns the event. No expiry check: as long as the token is unchanged nobody else has claimed the event, even
     * after its lease ran out (ADR-010 §2). {@code last_error} keeps the last failure, if any.
     *
     * @return 1, or 0 if the lease was lost
     */
    public int markProcessed(UUID id, String token) {
        return jdbcClient.sql("""
                        UPDATE outbox_events
                           SET status = 'PROCESSED', processed_at = clock_timestamp(),
                               locked_by = NULL, locked_at = NULL, locked_until = NULL, updated_at = clock_timestamp()
                         WHERE id = :id AND locked_by = :token AND status = 'PROCESSING'
                        """)
                .param("id", id)
                .param("token", token)
                .update();
    }

    /**
     * Lease renewal right before an external call (ADR-010 §3): only the token's owner, only while the lease is
     * still valid; an expired lease is never revived, even with the same token.
     *
     * @return 1, or 0 if the lease was lost or has expired
     */
    public int renewLease(UUID id, String token, Duration lease) {
        return jdbcClient.sql("""
                        UPDATE outbox_events
                           SET locked_until = clock_timestamp() + :leaseMillis * interval '1 millisecond',
                               updated_at = clock_timestamp()
                         WHERE id = :id AND locked_by = :token AND locked_until > clock_timestamp()
                           AND status = 'PROCESSING'
                        """)
                .param("id", id)
                .param("token", token)
                .param("leaseMillis", lease.toMillis())
                .update();
    }

    /**
     * A failed attempt (§6.8): {@code RETRY_SCHEDULED}, due {@code delay} after the database clock, with
     * {@code last_error}; the lease is released.
     *
     * @return 1, or 0 if the lease was lost
     */
    public int scheduleRetry(UUID id, String token, Duration delay, String lastError) {
        return jdbcClient.sql("""
                        UPDATE outbox_events
                           SET status = 'RETRY_SCHEDULED',
                               next_attempt_at = clock_timestamp() + :delayMillis * interval '1 millisecond',
                               last_error = :lastError,
                               locked_by = NULL, locked_at = NULL, locked_until = NULL, updated_at = clock_timestamp()
                         WHERE id = :id AND locked_by = :token AND status = 'PROCESSING'
                        """)
                .param("id", id)
                .param("token", token)
                .param("delayMillis", delay.toMillis())
                .param("lastError", lastError)
                .update();
    }

    /**
     * Dead letter (§6.8): {@code DEAD_LETTER} with {@code last_error}; the lease is released. Only an Admin replay
     * (OUT-005) brings the event back.
     *
     * @return 1, or 0 if the lease was lost
     */
    public int markDeadLetter(UUID id, String token, String lastError) {
        return jdbcClient.sql("""
                        UPDATE outbox_events
                           SET status = 'DEAD_LETTER', last_error = :lastError,
                               locked_by = NULL, locked_at = NULL, locked_until = NULL, updated_at = clock_timestamp()
                         WHERE id = :id AND locked_by = :token AND status = 'PROCESSING'
                        """)
                .param("id", id)
                .param("token", token)
                .param("lastError", lastError)
                .update();
    }

    /**
     * Reads and locks the event ({@code FOR UPDATE}) inside the caller's transaction, for an Admin operation that
     * decides on its current state. A {@code DEAD_LETTER} event is never leased, so this does not wait for a
     * worker.
     *
     * @return the event's state, or empty if there is no such event
     */
    public Optional<LockedEventRow> lockForAdmin(UUID id) {
        return jdbcClient.sql("""
                        SELECT event_type, status, attempt_count, last_error
                          FROM outbox_events
                         WHERE id = :id
                           FOR UPDATE
                        """)
                .param("id", id)
                .query((rs, rowNum) -> new LockedEventRow(rs.getString("event_type"), rs.getString("status"),
                        rs.getInt("attempt_count"), rs.getString("last_error")))
                .optional();
    }

    /**
     * Admin replay (OUT-005, {@code Architecture.md} §6.8): a {@code DEAD_LETTER} event becomes {@code PENDING}
     * again, due at once on the database clock, with {@code attempt_count = 0} (a full set of attempts) and no
     * {@code last_error}. Only a {@code DEAD_LETTER} event changes, so a replay of anything else changes no row.
     *
     * @return the new {@code next_attempt_at}, or empty if the event is not {@code DEAD_LETTER}
     */
    public Optional<Instant> replayDeadLetter(UUID id) {
        return jdbcClient.sql("""
                        UPDATE outbox_events
                           SET status = 'PENDING', attempt_count = 0, next_attempt_at = clock_timestamp(),
                               last_error = NULL, updated_at = clock_timestamp()
                         WHERE id = :id AND status = 'DEAD_LETTER'
                        RETURNING next_attempt_at
                        """)
                .param("id", id)
                .query((rs, rowNum) -> rs.getObject("next_attempt_at", OffsetDateTime.class).toInstant())
                .optional();
    }

    /**
     * For {@code flashforge_outbox_oldest_pending_age_seconds} ({@code Architecture.md} §13): how long the event that
     * has been due longest ({@code PENDING} or {@code RETRY_SCHEDULED}, {@code next_attempt_at} passed) has waited
     * for the dispatcher since it became due, in seconds; 0 if none is due. For a new event that is its age, since
     * it is due from its insert. {@code min(next_attempt_at)} under the predicate of {@code ix_outbox_events_due}
     * reads the first entry of that partial index, however long the backlog.
     */
    public double oldestDueAgeSeconds() {
        return jdbcClient.sql("""
                        SELECT COALESCE(EXTRACT(EPOCH FROM statement_timestamp() - min(next_attempt_at)), 0)
                          FROM outbox_events
                         WHERE status IN ('PENDING', 'RETRY_SCHEDULED') AND next_attempt_at <= statement_timestamp()
                        """)
                .query(Double.class)
                .single();
    }

    /** An event as {@link #lockForAdmin} read it. */
    public record LockedEventRow(String eventType, String status, int attemptCount, String lastError) {
    }

    /** An event as the claim returned it; {@code attemptCount} already counts this attempt. */
    public record ClaimedRow(UUID id, String eventType, UUID aggregateId, int schemaVersion, String payload,
            String correlationId, int attemptCount, String token) {
    }
}
