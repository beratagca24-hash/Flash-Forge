/**
 * Payment module: payment attempts, reconciliation and the {@code PaymentGateway} interface
 * ({@code Architecture.md} §4).
 *
 * <p>Opened by ORD-001, which creates the order's first attempt ({@code PENDING}). PAY-002 sends it: the
 * {@code OrderCreated} handler ({@code PaymentInitiationHandler}) records the dispatch (D0), calls the provider
 * through {@code PaymentGateway} and applies the outcome (T4, T5, T6, T7). The order and reservation parts of the
 * outcomes are reached through {@code OrderPaymentTransitions}, which the order module implements, so this module
 * does not depend on the order module. Layers: {@code api}, {@code application}, {@code domain},
 * {@code infrastructure}. Other modules use {@code application} and {@code domain} only (ADR-002).
 */
package com.flashforge.payment;
