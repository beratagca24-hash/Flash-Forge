package com.flashforge.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.flashforge.support.PostgresIntegrationTest;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * DB-011: the scans and claims of the workers, the gauges and the per-customer quota keep using their indexes
 * ({@code DatabaseDesign.md} §4.1). Each test seeds a table with mostly terminal rows and a few due ones, runs
 * {@code ANALYZE} and reads the plan of the repository's statement from {@code EXPLAIN (FORMAT JSON)}, with the
 * parameters bound as the repository binds them. The assertions name the index and rule out a sequential scan of
 * the large table; they never depend on timings.
 *
 * <p>The SQL texts are copies of the repository statements (same predicates, same order); a change there must be
 * repeated here.
 */
class CriticalQueryPlanIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final List<String> ALL_EVENT_TYPES = List.of("ReservationCreated", "ReservationExpired",
            "OrderCreated", "PaymentSucceeded", "PaymentFailed", "PaymentVoided", "PaymentOutcomeUnknown",
            "InventoryAdjusted");

    @Test
    void statementTimestampIsStableSoAScanCanUseItAsAnIndexCondition() {
        assertThat(jdbcClient.sql("SELECT provolatile FROM pg_proc WHERE proname = 'statement_timestamp'")
                .query(String.class).single()).isEqualTo("s");
        assertThat(jdbcClient.sql("SELECT provolatile FROM pg_proc WHERE proname = 'clock_timestamp'")
                .query(String.class).single()).isEqualTo("v");

        seedReservations();

        JsonNode plan = explain("""
                SELECT id FROM reservations
                 WHERE status = :active AND expires_at <= statement_timestamp()
                 ORDER BY expires_at LIMIT 1 FOR UPDATE SKIP LOCKED
                """, Map.of("active", "ACTIVE"));

        PlanNode scan = indexScanOn(plan, "ix_reservations_active_expires_at");
        assertThat(scan.indexCondition()).contains("statement_timestamp()");
    }

    @Test
    void reservationExpiryScanReadsThePartialIndexInExpiryOrder() {
        seedReservations();

        JsonNode plan = explain("""
                SELECT id FROM reservations
                 WHERE status = :active AND expires_at <= statement_timestamp()
                   AND id NOT IN (:excluded)
                 ORDER BY expires_at LIMIT 1 FOR UPDATE SKIP LOCKED
                """, Map.of("active", "ACTIVE", "excluded", List.of(UUID.randomUUID())));

        assertOrderedIndexScan(plan, "reservations", "ix_reservations_active_expires_at");
    }

    @Test
    void paymentReconciliationClaimReadsThePartialIndexInDueOrder() {
        seedPaymentAttempts();

        JsonNode plan = explain("""
                UPDATE payment_attempts
                   SET locked_by = :token, locked_at = clock_timestamp(),
                       locked_until = clock_timestamp() + :leaseMillis * interval '1 millisecond',
                       updated_at = clock_timestamp()
                 WHERE id = (SELECT id FROM payment_attempts
                              WHERE status = :unknown
                                AND next_reconcile_at <= statement_timestamp()
                                AND (locked_until IS NULL OR locked_until < statement_timestamp())
                              ORDER BY next_reconcile_at
                              LIMIT 1
                              FOR UPDATE SKIP LOCKED)
                RETURNING id
                """, Map.of("token", "instance:token", "leaseMillis", 60_000L, "unknown", "UNKNOWN"));

        assertOrderedIndexScan(plan, "payment_attempts", "ix_payment_attempts_unknown_next_reconcile");
    }

    @Test
    void stalePendingScanReadsThePartialIndexInDispatchOrder() {
        seedPaymentAttempts();

        JsonNode plan = explain("""
                SELECT id, correlation_id
                  FROM payment_attempts
                 WHERE status = :pending
                   AND authorization_started_at IS NOT NULL
                   AND authorization_started_at <= statement_timestamp() - :thresholdMillis * interval '1 millisecond'
                 ORDER BY authorization_started_at
                 LIMIT 1
                 FOR UPDATE SKIP LOCKED
                """, Map.of("pending", "PENDING", "thresholdMillis", 300_000L));

        assertOrderedIndexScan(plan, "payment_attempts", "ix_payment_attempts_stale_pending");
    }

    @Test
    void paymentGaugesReadOnlyTheirPartialIndexes() {
        seedPaymentAttempts();

        JsonNode overdue = explain("""
                SELECT count(*) AS overdue,
                       COALESCE(EXTRACT(EPOCH FROM statement_timestamp() - min(reconcile_deadline_at)), 0)
                           AS oldest_age_seconds
                  FROM payment_attempts
                 WHERE status = :unknown AND reconcile_deadline_at < statement_timestamp()
                """, Map.of("unknown", "UNKNOWN"));
        JsonNode notDispatched = explain("""
                SELECT COALESCE(EXTRACT(EPOCH FROM statement_timestamp() - min(created_at)), 0)
                  FROM payment_attempts
                 WHERE status = :pending AND authorization_started_at IS NULL
                """, Map.of("pending", "PENDING"));

        assertThat(indexScanOn(overdue, "ix_payment_attempts_unknown_deadline").indexCondition())
                .contains("statement_timestamp()");
        assertNoSequentialScan(overdue, "payment_attempts");
        indexScanOn(notDispatched, "ix_payment_attempts_not_dispatched");
        assertNoSequentialScan(notDispatched, "payment_attempts");
    }

    @Test
    void outboxClaimReadsTheClaimableIndexInDueOrder() {
        seedOutboxEvents(50);

        assertOrderedIndexScan(explainOutboxClaim(ALL_EVENT_TYPES), "outbox_events", "ix_outbox_events_claimable");
    }

    /**
     * The case V17 was made for: with a large backlog of due events the claim must still stop at the first entry of
     * {@code ix_outbox_events_claimable}, not collect and sort the whole backlog (BitmapOr + Sort before DB-011).
     */
    @Test
    void outboxClaimDoesNotSortABacklogOfDueEvents() {
        seedOutboxEvents(20_000);

        assertOrderedIndexScan(explainOutboxClaim(ALL_EVENT_TYPES), "outbox_events", "ix_outbox_events_claimable");
        assertOrderedIndexScan(explainOutboxClaim(List.of("OrderCreated")), "outbox_events",
                "ix_outbox_events_claimable");
    }

    @Test
    void outboxOldestDueGaugeReadsTheFirstEntryOfTheDueIndex() {
        seedOutboxEvents(50);

        JsonNode plan = explain("""
                SELECT COALESCE(EXTRACT(EPOCH FROM statement_timestamp() - min(next_attempt_at)), 0)
                  FROM outbox_events
                 WHERE status IN ('PENDING', 'RETRY_SCHEDULED') AND next_attempt_at <= statement_timestamp()
                """, Map.of());

        indexScanOn(plan, "ix_outbox_events_due");
        assertNoSequentialScan(plan, "outbox_events");
    }

    @Test
    void idempotencyCleanupReadsTheExpiryIndex() {
        jdbcClient.sql("""
                        INSERT INTO users (id, email, password_hash, display_name, role)
                        SELECT md5('plan-user-' || n)::uuid, 'plan-' || n || '@example.test', '{noop}x', 'User', 'CUSTOMER'
                          FROM generate_series(1, 100) n
                        """).update();
        // 30,000 records over the last ~24.2 hours: about 600 are past their 24-hour retention.
        jdbcClient.sql("""
                        INSERT INTO idempotency_records (id, scope, principal_id, idempotency_key, request_hash,
                                                         response_status, response_body, created_at, expires_at)
                        SELECT md5('plan-key-' || n)::uuid, 'RESERVATION_CREATE', md5('plan-user-' || (1 + n % 100))::uuid,
                               'key-' || n, repeat('a', 64), 201, '{}'::jsonb,
                               clock_timestamp() - n * interval '2900 milliseconds',
                               clock_timestamp() - n * interval '2900 milliseconds' + interval '24 hours'
                          FROM generate_series(1, 30000) n
                        """).update();
        analyze("users", "idempotency_records");

        JsonNode plan = explain("""
                DELETE FROM idempotency_records
                 WHERE id IN (SELECT id
                                FROM idempotency_records
                               WHERE expires_at < statement_timestamp()
                               LIMIT :limit
                                 FOR UPDATE SKIP LOCKED)
                """, Map.of("limit", 1000));

        // Only the choice of the expired rows is asserted. How the DELETE finds them again is the planner's cost
        // decision: a hash semi join over the whole table at this size, a nested loop over the primary key once a
        // batch is small against the table (300,000 rows in the DB-011 measurement, DatabaseDesign.md §4.1).
        assertThat(indexScanOn(plan, "ix_idempotency_records_expires_at").indexCondition())
                .contains("statement_timestamp()");
    }

    @Test
    void quotaUpsertAndReleaseUseThePrimaryKey() {
        seedReservations();
        // 20,000 rows: 10 campaigns x 20 products x 100 customers; on a table of a few pages a sequential scan is
        // cheaper than any index and says nothing.
        jdbcClient.sql("""
                        INSERT INTO products (id, sku, name, unit_price, currency, status)
                        SELECT md5('plan-product-' || p)::uuid, 'PLAN-P-' || p, 'Plan product', 100.00, 'TRY', 'ACTIVE'
                          FROM generate_series(1, 20) p
                        """).update();
        jdbcClient.sql("""
                        INSERT INTO campaigns (id, name, starts_at, ends_at, status)
                        SELECT md5('plan-campaign-' || c)::uuid, 'Plan campaign', clock_timestamp() - interval '1 day',
                               clock_timestamp() + interval '1 day', 'PUBLISHED'
                          FROM generate_series(1, 10) c
                        """).update();
        jdbcClient.sql("""
                        INSERT INTO customer_campaign_quotas (campaign_id, product_id, customer_id, held_quantity)
                        SELECT md5('plan-campaign-' || c)::uuid, md5('plan-product-' || p)::uuid,
                               md5('plan-user-' || n)::uuid, 1
                          FROM generate_series(1, 10) c, generate_series(1, 20) p, generate_series(1, 100) n
                        UNION ALL
                        SELECT md5('plan-campaign')::uuid, md5('plan-product')::uuid, md5('plan-user-' || n)::uuid, 1
                          FROM generate_series(1, 100) n
                        """).update();
        analyze("products", "campaigns", "customer_campaign_quotas");
        Map<String, Object> key = Map.of("campaignId", uuid("plan-campaign"), "productId", uuid("plan-product"),
                "customerId", uuid("plan-user-7"), "quantity", 1);

        JsonNode release = explain("""
                UPDATE customer_campaign_quotas
                   SET held_quantity = held_quantity - :quantity,
                       updated_at = clock_timestamp()
                 WHERE campaign_id = :campaignId
                   AND product_id = :productId
                   AND customer_id = :customerId
                   AND held_quantity >= :quantity
                """, key);
        JsonNode upsert = explain("""
                INSERT INTO customer_campaign_quotas AS q (campaign_id, product_id, customer_id, held_quantity, updated_at)
                VALUES (:campaignId, :productId, :customerId, :quantity, clock_timestamp())
                ON CONFLICT (campaign_id, product_id, customer_id)
                DO UPDATE SET held_quantity = q.held_quantity + EXCLUDED.held_quantity,
                              updated_at = EXCLUDED.updated_at
                WHERE q.held_quantity + EXCLUDED.held_quantity <= :limit
                """, Map.of("campaignId", uuid("plan-campaign"), "productId", uuid("plan-product"),
                "customerId", uuid("plan-user-7"), "quantity", 1, "limit", 5));

        indexScanOn(release, "pk_customer_campaign_quotas");
        assertNoSequentialScan(release, "customer_campaign_quotas");
        assertThat(upsert.path(0).path("Plan").path("Conflict Arbiter Indexes").toString())
                .contains("pk_customer_campaign_quotas");
    }

    /** 100 users, one campaign, 30,000 reservations: 300 ACTIVE (30 of them expired), the rest terminal. */
    private void seedReservations() {
        jdbcClient.sql("""
                        INSERT INTO users (id, email, password_hash, display_name, role)
                        SELECT md5('plan-user-' || n)::uuid, 'plan-' || n || '@example.test', '{noop}x', 'User', 'CUSTOMER'
                          FROM generate_series(1, 100) n
                        """).update();
        jdbcClient.sql("""
                        INSERT INTO products (id, sku, name, unit_price, currency, status)
                        VALUES (md5('plan-product')::uuid, 'PLAN-1', 'Plan product', 100.00, 'TRY', 'ACTIVE')
                        """).update();
        jdbcClient.sql("""
                        INSERT INTO campaigns (id, name, starts_at, ends_at, status)
                        VALUES (md5('plan-campaign')::uuid, 'Plan campaign', clock_timestamp() - interval '30 days',
                                clock_timestamp() + interval '1 day', 'PUBLISHED')
                        """).update();
        jdbcClient.sql("""
                        INSERT INTO reservations (id, customer_id, campaign_id, status, expires_at, created_at)
                        SELECT md5('plan-reservation-' || i)::uuid, md5('plan-user-' || (1 + i % 100))::uuid,
                               md5('plan-campaign')::uuid,
                               CASE WHEN i % 100 = 0 THEN 'ACTIVE' WHEN i % 100 < 50 THEN 'EXPIRED' ELSE 'CONFIRMED' END,
                               CASE WHEN i % 1000 = 0 THEN clock_timestamp() - interval '1 minute'
                                    WHEN i % 100 = 0 THEN clock_timestamp() + interval '10 minutes'
                                    ELSE clock_timestamp() - i * interval '1 minute' END,
                               clock_timestamp() - i * interval '1 minute' - interval '10 minutes'
                          FROM generate_series(1, 30000) i
                        """).update();
        analyze("users", "products", "campaigns", "reservations");
    }

    /**
     * 30,000 attempts on as many orders: 100 UNKNOWN (half due, a quarter overdue), 100 stale PENDING, 100 recent
     * PENDING, 100 never dispatched, the rest SUCCEEDED or FAILED.
     */
    private void seedPaymentAttempts() {
        seedReservations();
        jdbcClient.sql("""
                        INSERT INTO orders (id, order_number, reservation_id, customer_id, status, total_amount, currency)
                        SELECT md5('plan-order-' || i)::uuid, 'FF-PLAN-' || i, md5('plan-reservation-' || i)::uuid,
                               md5('plan-user-' || (1 + i % 100))::uuid, 'CONFIRMED', 100.00, 'TRY'
                          FROM generate_series(1, 30000) i
                        """).update();
        jdbcClient.sql("""
                        INSERT INTO payment_attempts (id, order_id, attempt_number, provider, status, amount, currency,
                                                      failure_code, next_reconcile_at, reconcile_deadline_at,
                                                      authorization_started_at, authorize_request_count)
                        SELECT md5('plan-attempt-' || i)::uuid, md5('plan-order-' || i)::uuid, 1, 'SIMULATED',
                               CASE WHEN i % 300 = 1 THEN 'UNKNOWN'
                                    WHEN i % 300 IN (2, 3, 4) THEN 'PENDING'
                                    WHEN i % 2 = 0 THEN 'SUCCEEDED' ELSE 'FAILED' END,
                               100.00, 'TRY',
                               CASE WHEN i % 300 NOT IN (1, 2, 3, 4) AND i % 2 = 1 THEN 'CARD_DECLINED' END,
                               CASE WHEN i % 300 = 1 THEN clock_timestamp()
                                        + CASE WHEN i % 600 = 1 THEN interval '-10 seconds' ELSE interval '1 hour' END END,
                               CASE WHEN i % 300 = 1 THEN clock_timestamp()
                                        + CASE WHEN i % 1200 = 1 THEN interval '-1 minute' ELSE interval '1 hour' END END,
                               CASE WHEN i % 300 = 4 THEN NULL
                                    WHEN i % 300 = 2 THEN clock_timestamp() - interval '10 minutes'
                                    WHEN i % 300 = 3 THEN clock_timestamp()
                                    ELSE clock_timestamp() - interval '1 day' END,
                               CASE WHEN i % 300 = 4 THEN 0 ELSE 1 END
                          FROM generate_series(1, 30000) i
                        """).update();
        analyze("orders", "payment_attempts");
    }

    /**
     * 50,000 events: {@code due} PENDING events that are due, 100 RETRY_SCHEDULED events due later, 20 PROCESSING
     * events (half of them with an expired lease), 100 DEAD_LETTER events, the rest PROCESSED.
     */
    private void seedOutboxEvents(int due) {
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   status, next_attempt_at, locked_by, locked_at, locked_until,
                                                   created_at, processed_at)
                        SELECT md5('plan-event-' || n)::uuid, 'ORDER', md5('plan-aggregate-' || n)::uuid,
                               (ARRAY['ReservationCreated', 'ReservationExpired', 'OrderCreated', 'PaymentSucceeded',
                                      'PaymentFailed', 'PaymentVoided', 'PaymentOutcomeUnknown',
                                      'InventoryAdjusted'])[1 + n % 8],
                               1, '{}'::jsonb, s.status,
                               CASE WHEN s.status = 'RETRY_SCHEDULED' THEN clock_timestamp() + interval '1 hour'
                                    ELSE clock_timestamp() - n * interval '1 second' END,
                               CASE WHEN s.status = 'PROCESSING' THEN 'instance:' || n END,
                               CASE WHEN s.status = 'PROCESSING' THEN clock_timestamp() - interval '1 minute' END,
                               CASE WHEN s.status = 'PROCESSING' THEN clock_timestamp()
                                        + CASE WHEN n % 2 = 0 THEN interval '-10 seconds' ELSE interval '1 hour' END END,
                               clock_timestamp() - n * interval '1 second',
                               CASE WHEN s.status = 'PROCESSED' THEN clock_timestamp() END
                          FROM generate_series(1, 50000) n
                         CROSS JOIN LATERAL (SELECT CASE WHEN n <= :due THEN 'PENDING'
                                                         WHEN n <= :due + 100 THEN 'RETRY_SCHEDULED'
                                                         WHEN n <= :due + 120 THEN 'PROCESSING'
                                                         WHEN n <= :due + 220 THEN 'DEAD_LETTER'
                                                         ELSE 'PROCESSED' END AS status) s
                        """).param("due", due).update();
        analyze("outbox_events");
    }

    private JsonNode explainOutboxClaim(List<String> eventTypes) {
        return explain("""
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
                RETURNING id
                """, Map.of("token", "instance:token", "leaseMillis", 60_000L, "eventTypes", eventTypes));
    }

    private void analyze(String... tables) {
        jdbcClient.sql("ANALYZE " + String.join(", ", tables)).update();
    }

    private JsonNode explain(String sql, Map<String, ?> parameters) {
        String json = jdbcClient.sql("EXPLAIN (FORMAT JSON) " + sql).params(parameters).query(String.class).single();
        return JSON.readTree(json);
    }

    /** The scan on {@code index} exists, no node sorts, and the large table is never read sequentially. */
    private static void assertOrderedIndexScan(JsonNode plan, String table, String index) {
        indexScanOn(plan, index);
        assertThat(nodes(plan)).extracting(PlanNode::type).doesNotContain("Sort", "Incremental Sort");
        assertNoSequentialScan(plan, table);
    }

    private static PlanNode indexScanOn(JsonNode plan, String index) {
        List<PlanNode> scans = nodes(plan).stream().filter(node -> index.equals(node.index())).toList();
        assertThat(scans).as("plan nodes on %s in %s", index, plan).isNotEmpty();
        assertThat(scans.getFirst().type()).isIn("Index Scan", "Index Only Scan", "Bitmap Index Scan");
        return scans.getFirst();
    }

    private static void assertNoSequentialScan(JsonNode plan, String table) {
        assertThat(nodes(plan)).as("plan %s", plan)
                .noneMatch(node -> "Seq Scan".equals(node.type()) && table.equals(node.relation()));
    }

    private static List<PlanNode> nodes(JsonNode explainResult) {
        List<PlanNode> nodes = new ArrayList<>();
        collect(explainResult.path(0).path("Plan"), nodes);
        return nodes;
    }

    private static void collect(JsonNode node, List<PlanNode> nodes) {
        nodes.add(new PlanNode(text(node, "Node Type"), text(node, "Relation Name"), text(node, "Index Name"),
                text(node, "Index Cond")));
        for (JsonNode child : node.path("Plans")) {
            collect(child, nodes);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null ? "" : value.asString();
    }

    /** PostgreSQL's {@code md5(seed)::uuid}, the IDs of the seeded rows. */
    private static UUID uuid(String seed) {
        try {
            byte[] md5 = MessageDigest.getInstance("MD5").digest(seed.getBytes(StandardCharsets.UTF_8));
            ByteBuffer digest = ByteBuffer.wrap(md5);
            return new UUID(digest.getLong(), digest.getLong());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record PlanNode(String type, String relation, String index, String indexCondition) {
    }
}
