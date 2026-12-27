package com.flashforge.payment.application;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.flashforge.identity.application.CurrentUser;
import com.flashforge.operations.application.AuditLog;
import com.flashforge.payment.domain.PaymentAttemptStatus;
import com.flashforge.payment.domain.PaymentNotFoundException;
import com.flashforge.payment.domain.PaymentNotReconcilableException;
import com.flashforge.payment.domain.ReconciliationInProgressException;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository;
import com.flashforge.payment.infrastructure.PaymentAttemptRepository.ClaimedAttemptRow;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;
import com.flashforge.shared.worker.LeaseTokens;
import com.flashforge.shared.worker.WorkerLeaseProperties;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Admin's manual reconciliation trigger (OPS-005, {@code Architecture.md} §6.10, {@code ApiSpecification.md}
 * §5): reconciles one {@code UNKNOWN} attempt now, with exactly the rules of the worker.
 *
 * <ol>
 *   <li><b>Claim</b>, in one READ COMMITTED transaction together with the {@code PAYMENT_RECONCILE_TRIGGERED} audit
 *       entry: the same lease columns, a new token and the same lease length as the worker's claim, for this
 *       attempt only ({@link PaymentAttemptRepository#claimById}). If no row changes, nothing is written: no attempt
 *       → {@code 404 PAYMENT_NOT_FOUND}; not {@code UNKNOWN} → {@code 409 PAYMENT_NOT_RECONCILABLE}; leased by the
 *       worker or another trigger → {@code 409 RECONCILIATION_IN_PROGRESS}.</li>
 *   <li><b>Reconcile</b> with {@link PaymentReconciler#reconcile}, the worker's own path: token-guarded renewal
 *       before each call; before the deadline {@code query}, and after {@code NOT_FOUND} {@code authorize} again
 *       with the same ID; after it {@code void}; the outcome (T4, T5, T7) or R1 under the token. There is no state
 *       logic here, and nothing the worker could not do: no forced {@code FAILED}, no release of stock, no change of
 *       the deadline.</li>
 * </ol>
 *
 * <p>The claim is retried on transient database errors; the provider calls are never retried here (the reconciler
 * reschedules instead). The request's correlation ID stays in the MDC, so the audit entry, the log lines and the
 * provider calls carry the Admin's request. Repeating the trigger is safe: a second one either finds the lease
 * taken or the attempt decided, or simply reconciles again.
 */
@Service
public class ManualReconciliation {

    static final String AUDIT_ACTION = "PAYMENT_RECONCILE_TRIGGERED";
    static final String AUDIT_ENTITY_TYPE = "PAYMENT_ATTEMPT";

    private static final Logger log = LoggerFactory.getLogger(ManualReconciliation.class);

    private final PaymentAttemptRepository attempts;
    private final PaymentReconciler reconciler;
    private final AuditLog auditLog;
    private final CurrentUser currentUser;
    private final TransientDbRetryExecutor retryExecutor;
    private final TransactionTemplate transaction;
    private final Duration lease;
    private final JsonMapper jsonMapper;

    public ManualReconciliation(PaymentAttemptRepository attempts, PaymentReconciler reconciler, AuditLog auditLog,
            CurrentUser currentUser, TransientDbRetryExecutor retryExecutor,
            PlatformTransactionManager transactionManager, WorkerLeaseProperties leaseProperties,
            JsonMapper jsonMapper) {
        this.attempts = Objects.requireNonNull(attempts, "attempts");
        this.reconciler = Objects.requireNonNull(reconciler, "reconciler");
        this.auditLog = Objects.requireNonNull(auditLog, "auditLog");
        this.currentUser = Objects.requireNonNull(currentUser, "currentUser");
        this.retryExecutor = Objects.requireNonNull(retryExecutor, "retryExecutor");
        this.transaction = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.lease = leaseProperties.lease();
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper");
    }

    /**
     * Claims and reconciles the attempt for the logged-in Admin. Must be called outside a transaction.
     *
     * @return the outcome; {@code nextReconcileAt} is the next check for {@code STILL_UNKNOWN}, {@code null} for a
     *     definite outcome
     * @throws PaymentNotFoundException if there is no such attempt
     * @throws PaymentNotReconcilableException if the attempt is not {@code UNKNOWN}
     * @throws ReconciliationInProgressException if somebody else holds its lease, also if another claim took the
     *     lease over during the reconciliation
     */
    public ManualReconciliationView trigger(UUID paymentAttemptId) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The manual reconciliation calls the payment provider and must run"
                    + " outside a transaction");
        }
        UUID actorId = currentUser.require().id();
        ClaimedAttempt claimed = retryExecutor.call(() -> transaction.execute(
                status -> claim(paymentAttemptId, actorId)));
        log.warn("Admin {} triggered the reconciliation of {}", actorId, claimed);
        ReconciliationResult result = reconciler.reconcile(claimed);
        return switch (result) {
            case SUCCEEDED, FAILED, VOIDED -> new ManualReconciliationView(paymentAttemptId, result, null);
            case STILL_UNKNOWN -> stillUnknown(paymentAttemptId);
            // A write failed after the call: the attempt is still UNKNOWN and keeps the lease until it expires, after
            // which the worker claims it; the next check is reported as that moment.
            case NOT_RECORDED -> stillUnknown(paymentAttemptId);
            case LEASE_LOST -> throw new ReconciliationInProgressException(paymentAttemptId);
        };
    }

    private ClaimedAttempt claim(UUID paymentAttemptId, UUID actorId) {
        ClaimedAttemptRow row = attempts.claimById(paymentAttemptId, LeaseTokens.next(), lease)
                .orElseThrow(() -> notClaimable(paymentAttemptId));
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("deadlinePassed", row.deadlinePassed());
        metadata.put("reconcileAttempts", row.reconcileAttempts());
        auditLog.record(actorId, AUDIT_ACTION, AUDIT_ENTITY_TYPE, paymentAttemptId, null,
                jsonMapper.writeValueAsString(metadata));
        return PaymentReconciler.toClaimed(row);
    }

    /** Why the claim changed no row; read in the claim's transaction, after the claim's statement. */
    private RuntimeException notClaimable(UUID paymentAttemptId) {
        PaymentAttemptStatus status = attempts.findStatus(paymentAttemptId).orElse(null);
        if (status == null) {
            return new PaymentNotFoundException(paymentAttemptId);
        }
        if (status != PaymentAttemptStatus.UNKNOWN) {
            return new PaymentNotReconcilableException(paymentAttemptId, status);
        }
        return new ReconciliationInProgressException(paymentAttemptId);
    }

    private ManualReconciliationView stillUnknown(UUID paymentAttemptId) {
        Instant nextCheckAt = retryExecutor.call(() -> attempts.findNextCheckAt(paymentAttemptId)).orElse(null);
        return new ManualReconciliationView(paymentAttemptId, ReconciliationResult.STILL_UNKNOWN, nextCheckAt);
    }

    /**
     * The answer of {@code POST /admin/payments/{paymentAttemptId}/reconcile}.
     *
     * @param outcome {@code SUCCEEDED}, {@code FAILED}, {@code VOIDED} or {@code STILL_UNKNOWN}
     * @param nextReconcileAt when reconciliation checks the attempt next; {@code null} once the outcome is definite
     */
    public record ManualReconciliationView(UUID paymentAttemptId,
            // The other two results never reach the client: trigger() maps them to STILL_UNKNOWN and to a 409.
            @Schema(allowableValues = {"SUCCEEDED", "FAILED", "VOIDED", "STILL_UNKNOWN"}) ReconciliationResult outcome,
            Instant nextReconcileAt) {
    }
}
