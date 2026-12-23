/**
 * Payment module: payment attempts, reconciliation and the {@code PaymentGateway} interface
 * ({@code Architecture.md} §4).
 *
 * <p>Opened by ORD-001, which creates the order's first attempt ({@code PENDING}). PAY-002 sends it: the
 * {@code OrderCreated} handler ({@code PaymentInitiationHandler}) records the dispatch (D0), calls the provider
 * through {@code PaymentGateway} and applies the outcome (T4, T5, T6, T7). The order and reservation parts of the
 * outcomes are reached through {@code OrderPaymentTransitions}, which the order module implements, so this module
 * does not depend on the order module.
 *
 * <p>Recovery (PAY-003, PAY-004): {@code PaymentReconciler} claims due {@code UNKNOWN} attempts one at a time
 * under a lease, queries the provider (re-authorizes with the same ID after {@code NOT_FOUND}) before the deadline,
 * voids after it, and applies T4, T5, T7 or reschedules (R1). {@code StalePendingRecoveryWorker} makes a dispatched
 * attempt that stayed {@code PENDING} too long {@code UNKNOWN} (T6'). Every transition of an attempt goes through
 * {@code PaymentAttemptTransitions}.
 *
 * <p>Overdue operations (OPS-005): {@code ManualReconciliation} lets an Admin reconcile one {@code UNKNOWN} attempt
 * now, claiming it with the worker's lease and token rules and reconciling it through {@code PaymentReconciler};
 * {@code PaymentGauges} keeps the overdue gauges. They live here, not in the operations module, because they
 * write and read {@code payment_attempts} ({@code Architecture.md} §4). Layers: {@code api}, {@code application}, {@code domain},
 * {@code infrastructure}. Other modules use {@code application} and {@code domain} only (ADR-002).
 */
package com.flashforge.payment;
