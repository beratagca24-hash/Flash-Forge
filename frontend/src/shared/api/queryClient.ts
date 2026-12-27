import { QueryClient } from '@tanstack/react-query';

import { isTransient, MAX_RETRIES, retryDelay } from './retry';

/** Creates a client with its own cache. The application needs one; every test needs a new one. */
export function createQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry: shouldRetryQuery,
        retryDelay,
        // Offline, fail with an error the user can see instead of waiting silently.
        networkMode: 'always',
        refetchOnReconnect: true,
      },
      // A repeated write must reuse its Idempotency-Key, so writes manage their own retries
      // (useIdempotentRequest). Offline they fail at once, for the same reason as queries.
      mutations: { retry: false, networkMode: 'always' },
    },
  });
}

function shouldRetryQuery(failureCount: number, error: Error): boolean {
  return failureCount < MAX_RETRIES && isTransient(error);
}
