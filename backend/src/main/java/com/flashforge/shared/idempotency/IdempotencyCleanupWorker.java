package com.flashforge.shared.idempotency;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import com.flashforge.shared.correlation.CorrelationId;

/**
 * Deletes idempotency records whose retention ended (OPS-006, ADR-007 §8). Records whose {@code expires_at} has
 * not passed are never deleted.
 *
 * <p>A run ({@link #runOnce()}) deletes in batches of {@code batch-size} (1000) with {@code SKIP LOCKED}, each
 * batch one statement and its own transaction, until a batch comes back short. The cleanup is best effort:
 * correctness never depends on it, because a record is replayed as long as it exists, expired or not.
 *
 * <p>Each batch is its own unit of work with a new correlation ID in the MDC (ADR-010 §5), removed afterwards.
 * Call {@link #runOnce()} on a worker scheduler thread, so that it uses the worker connection pool; its
 * schedule is set up in {@link IdempotencyCleanupConfiguration}.
 */
@Component
public class IdempotencyCleanupWorker {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyCleanupWorker.class);

    private final IdempotencyRecordRepository records;
    private final IdempotencyCleanupProperties properties;

    IdempotencyCleanupWorker(IdempotencyRecordRepository records, IdempotencyCleanupProperties properties) {
        this.records = records;
        this.properties = properties;
    }

    /**
     * One run. Must be called outside a transaction, so that every batch commits on its own.
     *
     * @return how many records were deleted
     */
    public int runOnce() {
        int total = 0;
        int deleted;
        do {
            MDC.put(CorrelationId.MDC_KEY, CorrelationId.generate());
            try {
                deleted = records.deleteExpired(properties.batchSize());
                if (deleted > 0) {
                    log.info("Deleted {} expired idempotency records", deleted);
                }
            } finally {
                MDC.remove(CorrelationId.MDC_KEY);
            }
            total += deleted;
        } while (deleted == properties.batchSize());
        return total;
    }
}
