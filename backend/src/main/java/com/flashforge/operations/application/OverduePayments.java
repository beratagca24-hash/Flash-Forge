package com.flashforge.operations.application;

import java.time.Instant;

/** The overdue payments of the operations summary, counted by the payment module (see {@link StatusCounts}). */
public interface OverduePayments {

    /**
     * The attempts of {@code GET /admin/payments?overdue=true}: {@code UNKNOWN} and past their reconciliation deadline
     * ({@code Architecture.md} §6.10). Reads without locks and joins the caller's transaction.
     *
     * @param now the database clock
     */
    long countOverdue(Instant now);
}
