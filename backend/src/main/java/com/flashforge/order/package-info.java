/**
 * Order module: orders and their items through their lifecycle ({@code Architecture.md} §4).
 *
 * <p>Opened by ORD-001 (creation, transition T2) and ORD-002 (reading). Layers: {@code api}, {@code application},
 * {@code domain}, {@code infrastructure}. Other modules must not depend on this module's {@code infrastructure}
 * ({@code Architecture.md} §5, ADR-002).
 */
package com.flashforge.order;
