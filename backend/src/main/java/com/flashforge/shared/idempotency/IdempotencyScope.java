package com.flashforge.shared.idempotency;

/**
 * The command a key belongs to ({@code idempotency_records.scope}). The same key may be used once per scope
 * and principal. {@code ADJUST_INVENTORY} (INV-003) is added with its command ({@code DatabaseDesign.md} §3.10).
 */
public enum IdempotencyScope {
    CREATE_RESERVATION,
    CREATE_ORDER
}
