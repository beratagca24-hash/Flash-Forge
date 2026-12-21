/**
 * Outbox module: events recorded in the same transaction as the change, and their lifecycle.
 *
 * <p>Layers: {@code api}, {@code application}, {@code domain}, {@code infrastructure}. Other modules must not
 * depend on this module's {@code infrastructure} ({@code Architecture.md} §5, ADR-002).
 */
package com.flashforge.outbox;
