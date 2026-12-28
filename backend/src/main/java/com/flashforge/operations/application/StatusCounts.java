package com.flashforge.operations.application;

import java.time.Instant;
import java.util.Map;

/**
 * A module's part of the operations summary: how many of its records are in each status. The module that owns the
 * table implements it, so that the operations module reads no foreign table and no module cycle appears (ADR-002).
 */
public interface StatusCounts {

    Subject subject();

    /**
     * Reads without locks and joins the caller's transaction.
     *
     * @param now the database clock, for a status that depends on the time
     * @return every status of the subject, also those without a record (0)
     */
    Map<? extends Enum<?>, Long> countByStatus(Instant now);

    /** The counted records; the summary needs exactly one implementation for each. */
    enum Subject {
        PRODUCTS, CAMPAIGNS, RESERVATIONS, ORDERS, PAYMENTS, EVENTS
    }
}
