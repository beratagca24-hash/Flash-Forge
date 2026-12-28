package com.flashforge.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;

import com.flashforge.outbox.application.ClaimedOutboxEvent;
import com.flashforge.outbox.application.OutboxDispatcher;
import com.flashforge.outbox.application.OutboxEventCompletion;
import com.flashforge.outbox.application.OutboxEventHandler;
import com.flashforge.outbox.application.OutboxEventHandlerRegistry;
import com.flashforge.outbox.application.OutboxRetryPolicy;
import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.outbox.infrastructure.OutboxEventRepository;
import com.flashforge.outbox.infrastructure.OutboxEventRepository.ClaimedRow;
import com.flashforge.payment.application.PaymentAttemptTransitions;
import com.flashforge.payment.application.PaymentGateway;
import com.flashforge.payment.application.PaymentInitiationHandler;
import com.flashforge.payment.application.PaymentProperties;
import com.flashforge.paymentsimulator.ChaosPaymentGateway;
import com.flashforge.paymentsimulator.PaymentSimulator;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;
import com.flashforge.shared.worker.LeaseTokens;
import com.flashforge.shared.worker.WorkerLeaseProperties;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.WorkerThread;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import tools.jackson.databind.json.JsonMapper;

/**
 * Shared fixtures of the payment tests (PAY-001, PAY-002). A pending order is inserted with SQL exactly as T1 + T2
 * leave it (reservation {@code PAYMENT_PENDING} with its stock reserved, order {@code PENDING_PAYMENT}, attempt
 * {@code PENDING} never dispatched, {@code ReservationCreated} already processed, {@code OrderCreated}
 * {@code PENDING} with the catalog payload), so every invariant of {@link com.flashforge.support.InvariantAssertions}
 * holds before the handler runs. Rounds run on a worker scheduler thread; times are relative to the database clock
 * (ADR-009). The chaos decorator and the simulator's default scenario are reset after every test.
 */
public abstract class PaymentTestSupport extends PostgresIntegrationTest {

    protected static final BigDecimal UNIT_PRICE = new BigDecimal("149.90");
    protected static final long STOCK = 10;

    @Autowired
    @Qualifier("workerTaskScheduler")
    protected ThreadPoolTaskScheduler workerTaskScheduler;

    @Autowired
    protected OutboxDispatcher applicationDispatcher;

    @Autowired
    protected OutboxEventHandlerRegistry handlerRegistry;

    @Autowired
    protected PaymentInitiationHandler applicationHandler;

    @Autowired
    protected PaymentSimulator simulator;

    @Autowired
    protected ChaosPaymentGateway chaos;

    @Autowired
    protected PaymentGateway gateway;

    @Autowired
    protected PaymentAttemptTransitions transitions;

    @Autowired
    protected OutboxEventCompletion completion;

    @Autowired
    protected OutboxEventRepository outboxEvents;

    @Autowired
    protected OutboxRetryPolicy retryPolicy;

    @Autowired
    protected TransientDbRetryExecutor retryExecutor;

    @Autowired
    protected WorkerLeaseProperties leaseProperties;

    @Autowired
    protected PaymentProperties paymentProperties;

    @Autowired
    protected PlatformTransactionManager transactionManager;

    @Autowired
    protected JsonMapper jsonMapper;

    @Autowired
    protected MeterRegistry meterRegistry;

    @Autowired
    protected ObservationRegistry observationRegistry;

    @AfterEach
    void resetPaymentProvider() {
        chaos.reset();
        simulator.setDefaultScenario(PaymentSimulator.Scenario.SUCCEED);
        MDC.clear();
    }

    /** A pending order of {@code quantity} units of a new product with {@link #STOCK} units on hand. */
    protected PendingOrder pendingOrder(int quantity) {
        UUID productId = testData.createProductWithStock(STOCK);
        return pendingOrder(productId, testData.createActiveCampaign(productId, UNIT_PRICE), quantity, null);
    }

    /**
     * A pending order of {@code quantity} units of an existing product in an existing campaign, as T1 + T2 leave it.
     *
     * @param correlationId stored with the reservation, attempt and events; {@code null} for none
     */
    protected PendingOrder pendingOrder(UUID productId, UUID campaignId, int quantity, String correlationId) {
        return pendingOrder(testData.createUser(), productId, campaignId, quantity, correlationId);
    }

    /** The same for an existing customer. */
    protected PendingOrder pendingOrder(UUID customerId, UUID productId, UUID campaignId, int quantity,
            String correlationId) {
        UUID reservationId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        BigDecimal amount = UNIT_PRICE.multiply(BigDecimal.valueOf(quantity));
        jdbcClient.sql("""
                        INSERT INTO reservations (id, customer_id, campaign_id, status, expires_at, correlation_id)
                        VALUES (:id, :customerId, :campaignId, 'PAYMENT_PENDING', clock_timestamp() + interval '10 minutes',
                                :correlationId)
                        """)
                .param("id", reservationId).param("customerId", customerId).param("campaignId", campaignId)
                .param("correlationId", correlationId).update();
        jdbcClient.sql("""
                        INSERT INTO reservation_items (id, reservation_id, product_id, quantity, unit_price, currency)
                        VALUES (gen_random_uuid(), :reservationId, :productId, :quantity, :unitPrice, 'TRY')
                        """)
                .param("reservationId", reservationId).param("productId", productId).param("quantity", quantity)
                .param("unitPrice", UNIT_PRICE).update();
        int reserved = jdbcClient.sql("""
                        UPDATE inventory SET reserved_quantity = reserved_quantity + :quantity
                         WHERE product_id = :productId AND on_hand_quantity - reserved_quantity >= :quantity
                        """)
                .param("productId", productId).param("quantity", quantity).update();
        assertThat(reserved).as("fixture stock").isEqualTo(1);
        testData.holdQuota(campaignId, productId, customerId, quantity);
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   correlation_id, status, attempt_count, processed_at)
                        VALUES (gen_random_uuid(), 'RESERVATION', :reservationId, 'ReservationCreated', 1, '{}'::jsonb,
                                :correlationId, 'PROCESSED', 1, clock_timestamp())
                        """)
                .param("reservationId", reservationId).param("correlationId", correlationId).update();
        jdbcClient.sql("""
                        INSERT INTO orders (id, order_number, reservation_id, customer_id, status, total_amount, currency)
                        VALUES (:id, 'FF-T-' || substr(CAST(:id AS text), 1, 13), :reservationId, :customerId, 'PENDING_PAYMENT',
                                :amount, 'TRY')
                        """)
                .param("id", orderId).param("reservationId", reservationId).param("customerId", customerId)
                .param("amount", amount).update();
        jdbcClient.sql("""
                        INSERT INTO order_items (id, order_id, product_id, quantity, unit_price, line_total)
                        VALUES (gen_random_uuid(), :orderId, :productId, :quantity, :unitPrice, :amount)
                        """)
                .param("orderId", orderId).param("productId", productId).param("quantity", quantity)
                .param("unitPrice", UNIT_PRICE).param("amount", amount).update();
        jdbcClient.sql("""
                        INSERT INTO payment_attempts (id, order_id, attempt_number, provider, status, amount, currency,
                                                      correlation_id)
                        VALUES (:id, :orderId, 1, 'SIMULATED', 'PENDING', :amount, 'TRY', :correlationId)
                        """)
                .param("id", attemptId).param("orderId", orderId).param("amount", amount)
                .param("correlationId", correlationId).update();
        String payload = "{\"orderId\":\"" + orderId + "\",\"reservationId\":\"" + reservationId
                + "\",\"paymentAttemptId\":\"" + attemptId + "\",\"amount\":\"" + amount.toPlainString()
                + "\",\"currency\":\"TRY\"}";
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   correlation_id, status, next_attempt_at)
                        VALUES (:id, 'ORDER', :orderId, 'OrderCreated', 1, CAST(:payload AS jsonb), :correlationId, 'PENDING',
                                clock_timestamp())
                        """)
                .param("id", eventId).param("orderId", orderId).param("payload", payload)
                .param("correlationId", correlationId).update();
        return new PendingOrder(orderId, reservationId, attemptId, productId, eventId, quantity, amount);
    }

    protected int runRound(OutboxDispatcher dispatcher) {
        return WorkerThread.call(workerTaskScheduler, dispatcher::runOnce);
    }

    /** A payment handler on {@code paymentGateway}, otherwise built from the application's beans. */
    protected PaymentInitiationHandler handlerWith(PaymentGateway paymentGateway) {
        return new PaymentInitiationHandler(transitions, paymentGateway, completion, retryExecutor,
                transactionManager, jsonMapper, paymentProperties);
    }

    /** A dispatcher with exactly this handler (types without one are marked PROCESSED, as the catalog allows). */
    protected OutboxDispatcher dispatcherWith(OutboxEventHandler handler) {
        return new OutboxDispatcher(outboxEvents, new OutboxEventHandlerRegistry(List.of(handler)), retryPolicy,
                retryExecutor, leaseProperties, 50, meterRegistry, observationRegistry);
    }

    /** Claims the next due {@code OrderCreated} event as a worker would (a new token), and nothing else. */
    protected ClaimedOutboxEvent claimOrderCreated() {
        ClaimedRow row = WorkerThread.call(workerTaskScheduler, () -> outboxEvents.claimNext(
                List.of(OutboxEventType.ORDER_CREATED.eventName()), LeaseTokens.next(), leaseProperties.lease())
                .orElseThrow());
        return new ClaimedOutboxEvent(row.id(), OutboxEventType.ofEventName(row.eventType()), row.aggregateId(),
                row.schemaVersion(), row.payload(), row.correlationId(), row.attemptCount(), row.token());
    }

    /** Moves the lease of a {@code PROCESSING} event into the past, relative to the database clock. */
    protected void expireLease(UUID eventId) {
        int changed = jdbcClient.sql("""
                        UPDATE outbox_events SET locked_at = clock_timestamp() - interval '31 seconds',
                               locked_until = clock_timestamp() - interval '1 second'
                         WHERE id = :id AND status = 'PROCESSING'
                        """).param("id", eventId).update();
        assertThat(changed).as("a PROCESSING event to expire").isEqualTo(1);
    }

    protected Map<String, Object> attempt(UUID attemptId) {
        return jdbcClient.sql("""
                        SELECT status, failure_code, authorization_started_at, authorize_request_count, locked_by,
                               locked_at, locked_until, next_reconcile_at, reconcile_deadline_at, reconcile_attempts,
                               EXTRACT(EPOCH FROM reconcile_deadline_at - updated_at) AS deadline_seconds,
                               EXTRACT(EPOCH FROM next_reconcile_at - updated_at) AS first_check_seconds
                          FROM payment_attempts WHERE id = :id
                        """).param("id", attemptId).query().singleRow();
    }

    protected String attemptStatus(UUID attemptId) {
        return jdbcClient.sql("SELECT status FROM payment_attempts WHERE id = :id").param("id", attemptId)
                .query(String.class).single();
    }

    protected OffsetDateTime authorizationStartedAt(UUID attemptId) {
        return jdbcClient.sql("SELECT authorization_started_at FROM payment_attempts WHERE id = :id")
                .param("id", attemptId).query(OffsetDateTime.class).single();
    }

    protected String orderStatus(UUID orderId) {
        return jdbcClient.sql("SELECT status FROM orders WHERE id = :id").param("id", orderId).query(String.class)
                .single();
    }

    protected String reservationStatus(UUID reservationId) {
        return jdbcClient.sql("SELECT status FROM reservations WHERE id = :id").param("id", reservationId)
                .query(String.class).single();
    }

    protected StockSnapshot stock(UUID productId) {
        return invariantAssertions.stockOf(productId);
    }

    protected Map<String, Object> event(UUID eventId) {
        return jdbcClient.sql("""
                        SELECT status, attempt_count, locked_by, locked_until, processed_at, last_error
                          FROM outbox_events WHERE id = :id
                        """).param("id", eventId).query().singleRow();
    }

    protected String eventStatus(UUID eventId) {
        return jdbcClient.sql("SELECT status FROM outbox_events WHERE id = :id").param("id", eventId)
                .query(String.class).single();
    }

    /** The payment events of the attempt, by type. */
    protected long paymentEvents(UUID attemptId, OutboxEventType type) {
        return jdbcClient.sql("""
                        SELECT count(*) FROM outbox_events
                         WHERE aggregate_type = 'PAYMENT' AND aggregate_id = :id AND event_type = :type
                        """).param("id", attemptId).param("type", type.eventName()).query(Long.class).single();
    }

    /** The payload (as JSON text) and correlation ID of the attempt's only event of {@code type}. */
    protected Map<String, Object> paymentEvent(UUID attemptId, OutboxEventType type) {
        return jdbcClient.sql("""
                        SELECT payload::text AS payload, correlation_id, status
                          FROM outbox_events
                         WHERE aggregate_type = 'PAYMENT' AND aggregate_id = :id AND event_type = :type
                        """).param("id", attemptId).param("type", type.eventName()).query().singleRow();
    }

    /** The simulator's row of the attempt; empty if it has none (read through the core pool, schema-qualified). */
    protected Map<String, Object> simulatedPayment(UUID attemptId) {
        return jdbcClient.sql("""
                        SELECT status, amount, currency, failure_code, authorize_calls
                          FROM payment_simulator.simulated_payments WHERE payment_attempt_id = :id
                        """).param("id", attemptId).query().listOfRows().stream().findFirst().orElse(Map.of());
    }

    protected long simulatedPayments() {
        return jdbcClient.sql("SELECT count(*) FROM payment_simulator.simulated_payments").query(Long.class)
                .single();
    }

    protected double leaseLostCount() {
        Counter counter = meterRegistry.find("flashforge.worker.lease.lost").tag("worker", "outbox").counter();
        return counter == null ? 0 : counter.count();
    }

    protected double deadLetterCount() {
        Counter counter = meterRegistry.find("flashforge.outbox.dead.letter").counter();
        return counter == null ? 0 : counter.count();
    }

    protected static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new AssertionError("latch not released");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    /**
     * An {@code ACTIVE} reservation as T1 leaves it: reservation, item, reserved stock, quota and its
     * {@code ReservationCreated} event.
     */
    protected UUID activeReservation(UUID customerId, UUID productId, UUID campaignId, int quantity) {
        UUID reservationId = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO reservations (id, customer_id, campaign_id, status, expires_at)
                        VALUES (:id, :customerId, :campaignId, 'ACTIVE', clock_timestamp() + interval '10 minutes')
                        """)
                .param("id", reservationId).param("customerId", customerId).param("campaignId", campaignId).update();
        jdbcClient.sql("""
                        INSERT INTO reservation_items (id, reservation_id, product_id, quantity, unit_price, currency)
                        VALUES (gen_random_uuid(), :reservationId, :productId, :quantity, :unitPrice, 'TRY')
                        """)
                .param("reservationId", reservationId).param("productId", productId).param("quantity", quantity)
                .param("unitPrice", new BigDecimal("149.90")).update();
        assertThat(jdbcClient.sql("""
                        UPDATE inventory SET reserved_quantity = reserved_quantity + :quantity
                         WHERE product_id = :productId AND on_hand_quantity - reserved_quantity >= :quantity
                        """)
                .param("productId", productId).param("quantity", quantity).update()).isEqualTo(1);
        testData.holdQuota(campaignId, productId, customerId, quantity);
        jdbcClient.sql("""
                        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, schema_version, payload,
                                                   status, attempt_count, processed_at)
                        VALUES (gen_random_uuid(), 'RESERVATION', :reservationId, 'ReservationCreated', 1, '{}'::jsonb,
                                'PROCESSED', 1, clock_timestamp())
                        """)
                .param("reservationId", reservationId).update();
        return reservationId;
    }

    /** A pending order as the fixture inserted it. */
    public record PendingOrder(UUID orderId, UUID reservationId, UUID attemptId, UUID productId, UUID eventId,
            int quantity, BigDecimal amount) {
    }

    /**
     * A gateway around the application's that counts the {@code authorize} calls and runs a test hook after each
     * call, before its answer (or failure) reaches the handler: the place "after {@code authorize}, before the
     * outcome transaction" of P-02, O-15 and P-06.
     */
    protected static final class HookedGateway implements PaymentGateway {

        private final PaymentGateway delegate;
        private final AtomicInteger authorizeCalls = new AtomicInteger();
        private volatile Runnable afterAuthorize = () -> {
        };

        public HookedGateway(PaymentGateway delegate) {
            this.delegate = delegate;
        }

        public HookedGateway afterAuthorize(Runnable hook) {
            this.afterAuthorize = hook;
            return this;
        }

        public int authorizeCalls() {
            return authorizeCalls.get();
        }

        @Override
        public Authorization authorize(UUID paymentAttemptId, BigDecimal amount, String currency) {
            authorizeCalls.incrementAndGet();
            try {
                return delegate.authorize(paymentAttemptId, amount, currency);
            } finally {
                afterAuthorize.run();
            }
        }

        @Override
        public Query query(UUID paymentAttemptId) {
            return delegate.query(paymentAttemptId);
        }

        @Override
        public VoidResult voidAuthorization(UUID paymentAttemptId) {
            return delegate.voidAuthorization(paymentAttemptId);
        }
    }

    /** Stands for a worker that dies: nothing after it runs, nothing is recorded on the event. */
    protected static final class SimulatedCrash extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public SimulatedCrash() {
            super("simulated worker crash");
        }
    }
}
