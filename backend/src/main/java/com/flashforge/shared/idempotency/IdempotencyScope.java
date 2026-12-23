package com.flashforge.shared.idempotency;

/**
 * The command a key belongs to ({@code idempotency_records.scope}). The same key may be used once per scope
 * and principal ({@code DatabaseDesign.md} §3.10).
 */
public enum IdempotencyScope {
    CREATE_RESERVATION,
    CREATE_ORDER,
    /** The Admin stock adjustment (INV-003); the principal is the Admin. */
    ADJUST_INVENTORY
}
