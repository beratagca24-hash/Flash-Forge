/**
 * Idempotent commands (ADR-007): the {@code Idempotency-Key} header, the claim of a key in
 * {@code idempotency_records} and the replay of a stored response. Only {@link
 * com.flashforge.shared.idempotency.IdempotentCommandExecutor} writes that table.
 */
package com.flashforge.shared.idempotency;
