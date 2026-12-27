import type { QueryClient } from '@tanstack/react-query';

import { apiRequest } from '../../../shared/api/client';
import type { EventStatus } from './statuses';

/** What an administrator can do about records that are stuck (ApiSpecification.md §5, §5.4). */

export interface ReplayedEvent {
  eventId: string;
  eventType: string;
  status: EventStatus;
  attemptCount: number;
  nextAttemptAt: string;
}

/** Puts a DEAD_LETTER event back into the queue. */
export function replayEvent(eventId: string): Promise<ReplayedEvent> {
  return apiRequest(`/admin/events/${encodeURIComponent(eventId)}/replay`, { method: 'POST' });
}

export interface Reconciliation {
  paymentAttemptId: string;
  outcome: 'SUCCEEDED' | 'FAILED' | 'VOIDED' | 'STILL_UNKNOWN';
  /** Null once the outcome is definite. */
  nextReconcileAt: string | null;
}

/**
 * Two calls to the provider (3 s each) and one lock with its repetitions (about 6 s) fit in. When the
 * backend takes longer, the outcome is unknown here, and the list shows what became of the payment.
 */
const RECONCILE_TIMEOUT_MS = 20_000;

/** Asks the provider about an UNKNOWN payment now; after its deadline, the payment is voided. */
export function reconcilePayment(paymentAttemptId: string): Promise<Reconciliation> {
  return apiRequest(`/admin/payments/${encodeURIComponent(paymentAttemptId)}/reconcile`, {
    method: 'POST',
    timeoutMs: RECONCILE_TIMEOUT_MS,
  });
}

/** Both can change payments, orders, reservations, stock and events, and so every number. */
export function invalidateRecords(queryClient: QueryClient): void {
  void queryClient.invalidateQueries({ queryKey: ['admin'] });
}
