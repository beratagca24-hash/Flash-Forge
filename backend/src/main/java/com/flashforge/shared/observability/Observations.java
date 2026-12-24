package com.flashforge.shared.observability;

import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

import com.flashforge.shared.error.BusinessException;
import com.flashforge.shared.error.ErrorCode;
import com.flashforge.shared.transaction.DatabaseFailures;

import io.micrometer.observation.Observation;

/**
 * Runs a unit of work inside a Micrometer {@link Observation} (OPS-003, OPS-004): one span and one timer whose
 * low-cardinality key {@value #OUTCOME} comes from a fixed set, so the metric never grows with the data.
 *
 * <p>Key values must never carry passwords, session IDs, CSRF tokens, request bodies or personal data. IDs of
 * records (reservation, order, event, attempt) are allowed only as high-cardinality key values: they reach the
 * span, never a metric tag.
 */
public final class Observations {

    /** The low-cardinality key that classifies the result. */
    public static final String OUTCOME = "outcome";

    /** A business rule refused the command ({@link BusinessException}) and no specific outcome was named for it. */
    public static final String REFUSED = "refused";

    /** The database was temporarily overloaded: the API answers {@code 503 SERVICE_BUSY}. */
    public static final String BUSY = "busy";

    /** Any other failure. */
    public static final String ERROR = "error";

    /**
     * A worker unit that found nothing to do. Its timer counts it; its span is not exported
     * ({@code ObservabilityConfiguration}), so an idle worker does not produce a trace per poll.
     */
    public static final String NONE_DUE = "none_due";

    private Observations() {
    }

    /**
     * Starts {@code observation}, runs {@code command} in its scope and stops it. The outcome is
     * {@code outcomeOfResult} of the result; for a {@link BusinessException} the value {@code refusals} names for
     * its error code, otherwise {@value #REFUSED} (an expected refusal, not an error of the span); {@value #BUSY}
     * for a temporarily overloaded database and {@value #ERROR} for anything else, both recorded as the span's
     * error. The exception is rethrown unchanged.
     */
    public static <T> T observe(Observation observation, Supplier<T> command,
            Function<? super T, String> outcomeOfResult, Map<ErrorCode, String> refusals) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(outcomeOfResult, "outcomeOfResult");
        Objects.requireNonNull(refusals, "refusals");
        observation.start();
        try (Observation.Scope scope = observation.openScope()) {
            T result = command.get();
            observation.lowCardinalityKeyValue(OUTCOME, outcomeOfResult.apply(result));
            return result;
        } catch (BusinessException refusal) {
            observation.lowCardinalityKeyValue(OUTCOME, refusals.getOrDefault(refusal.errorCode(), REFUSED));
            throw refusal;
        } catch (RuntimeException | Error failure) {
            observation.lowCardinalityKeyValue(OUTCOME, DatabaseFailures.isServiceBusy(failure) ? BUSY : ERROR);
            observation.error(failure);
            throw failure;
        } finally {
            observation.stop();
        }
    }
}
