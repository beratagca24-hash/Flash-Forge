package com.flashforge.shared.idempotency;

/**
 * The command a key belongs to ({@code idempotency_records.scope}). The same key may be used once per scope
 * and principal. {@code CREATE_ORDER} (ORD-001) and {@code ADJUST_INVENTORY} (INV-003) are added with
 * their commands ({@code DatabaseDesign.md} §3.10).
 */
public enum IdempotencyScope {
    CREATE_RESERVATION
}
