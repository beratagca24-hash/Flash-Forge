import { ApiError, NetworkError, RequestTimeoutError } from './errors';

/** Automatic repetitions of one request, queries and idempotent writes alike. */
export const MAX_RETRIES = 2;
const MAX_RETRY_DELAY_MS = 30_000;
const TRANSIENT_STATUSES = [502, 503, 504];

/** Whether the same request may succeed a moment later. */
export function isTransient(error: Error): boolean {
  if (error instanceof ApiError) {
    return TRANSIENT_STATUSES.includes(error.status);
  }
  return error instanceof NetworkError || error instanceof RequestTimeoutError;
}

/** One second, then two, or longer when the server asks for it with Retry-After. */
export function retryDelay(failureCount: number, error: Error): number {
  const backoff = 1000 * 2 ** failureCount;
  const requested = error instanceof ApiError ? (error.retryAfterSeconds ?? 0) * 1000 : 0;
  return Math.min(Math.max(backoff, requested), MAX_RETRY_DELAY_MS);
}
