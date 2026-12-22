/**
 * Payment module: payment attempts, reconciliation and the {@code PaymentGateway} interface
 * ({@code Architecture.md} §4).
 *
 * <p>Opened by ORD-001, which creates the order's first attempt ({@code PENDING}); nothing sends it to the payment
 * provider before PAY-002. Layers: {@code api}, {@code application}, {@code domain}, {@code infrastructure}. Other
 * modules use {@code application} and {@code domain} only (ADR-002).
 */
package com.flashforge.payment;
