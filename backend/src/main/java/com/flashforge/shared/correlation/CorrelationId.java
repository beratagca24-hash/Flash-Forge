package com.flashforge.shared.correlation;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The correlation ID that ties together the log lines and responses of one unit of work
 * ({@code ApiSpecification.md} §2).
 *
 * <p>The value lives in the SLF4J MDC under {@link #MDC_KEY}. The MDC is bound to the current thread and is
 * <b>not</b> carried over to other threads: code that hands work to another thread has to set it there
 * itself, and remove it when the work is done.
 */
public final class CorrelationId {

    public static final String HEADER = "X-Correlation-ID";

    public static final String MDC_KEY = "correlationId";

    /**
     * 64 characters is the width of the {@code correlation_id} columns. The character set keeps a
     * client-supplied value from forging log lines or response headers.
     */
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    private CorrelationId() {
    }

    /**
     * Returns {@code candidate} if it is a well-formed correlation ID, otherwise a new random one.
     *
     * @param candidate a value from outside this unit of work, such as a request header; may be {@code null}
     */
    public static String resolve(String candidate) {
        if (candidate != null && VALID.matcher(candidate).matches()) {
            return candidate;
        }
        return generate();
    }

    /**
     * A new random correlation ID, for a unit of work that nothing outside started, such as one record of a
     * background worker (ADR-010 §5).
     */
    public static String generate() {
        return UUID.randomUUID().toString();
    }
}
