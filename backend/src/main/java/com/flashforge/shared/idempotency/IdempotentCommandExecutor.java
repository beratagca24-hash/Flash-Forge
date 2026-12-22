package com.flashforge.shared.idempotency;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import com.flashforge.shared.idempotency.IdempotencyRecordRepository.StoredRecord;
import com.flashforge.shared.transaction.CommandTransaction;

import tools.jackson.databind.json.JsonMapper;

/**
 * The template every idempotent command runs through (ADR-007 §3). In one transaction:
 * claim the key → run the command → store its response → commit.
 *
 * <ul>
 *   <li><b>Same key, same content, earlier success:</b> the stored response is returned as a replay and the
 *       command does not run.</li>
 *   <li><b>Same key, different content:</b> {@link IdempotencyKeyReusedException}; nothing changes.</li>
 *   <li><b>Same key in flight:</b> the claim waits for the other transaction. After its commit the stored
 *       response is replayed (or the content conflict reported); after its rollback this request runs.</li>
 *   <li><b>Failure:</b> any exception rolls the whole transaction back, the claim included, so a failed
 *       request leaves no record and may be sent again with the same key (ADR-007 §4).</li>
 * </ul>
 *
 * <p>The claim is the first write of the transaction, so it is also its first lock and same-key requests
 * queue before they touch any other row ({@code Architecture.md} §8). The executor therefore opens the
 * transaction itself and refuses to join one: call it from outside any transaction, normally inside
 * {@link com.flashforge.shared.transaction.TransientDbRetryExecutor}. Use cases never write
 * {@code idempotency_records} themselves.
 */
@Component
public class IdempotentCommandExecutor {

    /** A conflicting record vanished between the claim and the read only if cleanup deleted it; claim again. */
    private static final int MAX_CLAIMS = 2;

    private final IdempotencyRecordRepository records;
    private final JsonMapper jsonMapper;

    IdempotentCommandExecutor(IdempotencyRecordRepository records, JsonMapper jsonMapper) {
        this.records = records;
        this.jsonMapper = jsonMapper;
    }

    /**
     * @param successStatus the HTTP status of a successful response; stored and replayed with the body
     * @param responseType the body type; the body is stored as its JSON and read back into this type on replay
     * @param command the command's effect; runs inside this transaction at most once per call
     * @throws IdempotencyKeyReusedException if the key holds a response for different content
     * @throws IllegalStateException if called inside an existing transaction
     */
    @CommandTransaction
    public <R> IdempotentResult<R> execute(IdempotentRequest request, HttpStatus successStatus, Class<R> responseType,
            Supplier<R> command) {
        if (!TransactionAspectSupport.currentTransactionStatus().isNewTransaction()) {
            throw new IllegalStateException("An idempotent command must start its own transaction");
        }
        String requestHash = request.requestHash();
        for (int claim = 1; ; claim++) {
            UUID recordId = UUID.randomUUID();
            if (records.claim(recordId, request, requestHash)) {
                R response = Objects.requireNonNull(command.get(), "command response");
                records.complete(recordId, successStatus.value(), jsonMapper.writeValueAsString(response));
                return new IdempotentResult<>(successStatus, response, false);
            }
            Optional<StoredRecord> stored = records.find(request);
            if (stored.isPresent()) {
                return replay(stored.get(), requestHash, responseType);
            }
            if (claim == MAX_CLAIMS) {
                throw new IllegalStateException("Idempotency key could be neither claimed nor read");
            }
        }
    }

    private <R> IdempotentResult<R> replay(StoredRecord stored, String requestHash, Class<R> responseType) {
        if (!stored.requestHash().equals(requestHash)) {
            throw new IdempotencyKeyReusedException();
        }
        return new IdempotentResult<>(HttpStatus.valueOf(stored.responseStatus()),
                jsonMapper.readValue(stored.responseBodyJson(), responseType), true);
    }
}
