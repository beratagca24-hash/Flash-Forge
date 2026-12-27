import { QueryClient } from '@tanstack/react-query';

import { ApiError, NetworkError, RequestTimeoutError } from './errors';

const MAX_QUERY_RETRIES = 2;
const MAX_RETRY_DELAY_MS = 30_000;
const TRANSIENT_STATUSES = [502, 503, 504];

/** Creates a client with its own cache. The application needs one; every test needs a new one. */
export function createQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry: shouldRetryQuery,
        retryDelay: queryRetryDelay,
        // Offline, fail with an error the user can see instead of waiting silently.
        networkMode: 'always',
        refetchOnReconnect: true,
      },
      // A repeated write must reuse its Idempotency-Key, so writes manage their own retries
      // (FrontendArchitecture §6.2).
      mutations: { retry: false },
    },
  });
}

function shouldRetryQuery(failureCount: number, error: Error): boolean {
  return failureCount < MAX_QUERY_RETRIES && isTransient(error);
}

function isTransient(error: Error): boolean {
  if (error instanceof ApiError) {
    return TRANSIENT_STATUSES.includes(error.status);
  }
  return error instanceof NetworkError || error instanceof RequestTimeoutError;
}

function queryRetryDelay(failureCount: number, error: Error): number {
  const backoff = 1000 * 2 ** failureCount;
  const requested = error instanceof ApiError ? (error.retryAfterSeconds ?? 0) * 1000 : 0;
  return Math.min(Math.max(backoff, requested), MAX_RETRY_DELAY_MS);
}
