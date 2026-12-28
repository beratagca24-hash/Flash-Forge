/**
 * Operations module: admin queries, the audit log and overdue payment operations ({@code Architecture.md} §4).
 *
 * <p>Opened by CAM-001 for the audit log. The admin lists (OPS-001) and the overdue payment operations (OPS-005)
 * are in the modules whose tables they read and write; they record their actions through {@code AuditLog}. The
 * operations summary is here, but each module counts its own table ({@code StatusCounts}).
 * Layers: {@code api}, {@code application}, {@code domain}, {@code infrastructure}. Other modules use
 * {@code application} only (ADR-002).
 */
package com.flashforge.operations;
