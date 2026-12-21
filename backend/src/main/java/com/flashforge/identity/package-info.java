/**
 * Identity and access module: user records, sessions, the principal, ownership and role checks (ADR-012).
 *
 * <p>Layers: {@code api}, {@code application}, {@code domain}, {@code infrastructure}. Other modules must not
 * depend on this module's {@code infrastructure} ({@code Architecture.md} §5, ADR-002).
 */
package com.flashforge.identity;
