/**
 * Outbox module: events recorded in the same transaction as the change, and their lifecycle: the dispatcher's
 * claim, lease, retry and dead letter (OUT-002 - OUT-004), and the Admin replay of a dead letter (OUT-005).
 *
 * <p>Layers: {@code api}, {@code application}, {@code domain}, {@code infrastructure}. Other modules must not
 * depend on this module's {@code infrastructure} ({@code Architecture.md} §5, ADR-002).
 */
package com.flashforge.outbox;
