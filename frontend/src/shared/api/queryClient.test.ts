import type { QueryClient } from '@tanstack/react-query';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

import {
  ApiError,
  InvalidResponseError,
  NetworkError,
  RequestAbortedError,
  RequestTimeoutError,
} from './errors';
import { createQueryClient } from './queryClient';

let queryClient: QueryClient;

beforeEach(() => {
  vi.useFakeTimers();
  queryClient = createQueryClient();
});

afterEach(() => {
  queryClient.clear();
  vi.useRealTimers();
});

/** Runs a query that always fails and returns how often it was attempted. */
async function attemptsFor(error: Error): Promise<number> {
  const queryFn = vi.fn(() => Promise.reject(error));
  const result = queryClient.fetchQuery({ queryKey: ['x'], queryFn, retry: retryOption() });
  const failed = expect(result).rejects.toBe(error);
  await vi.runAllTimersAsync();
  await failed;
  return queryFn.mock.calls.length;
}

/** fetchQuery turns retries off unless it gets the option, so hand it the configured default. */
function retryOption() {
  const retry = queryClient.getDefaultOptions().queries?.retry;
  if (retry === undefined) {
    throw new Error('No query retry policy is configured');
  }
  return retry;
}

it.each([
  new NetworkError('offline'),
  new RequestTimeoutError('slow'),
  new ApiError({ status: 502 }),
  new ApiError({ status: 503, code: 'SERVICE_BUSY', retryAfterSeconds: 1 }),
  new ApiError({ status: 504 }),
])('retries a query twice after a transient failure: $message', async (error) => {
  expect(await attemptsFor(error)).toBe(3);
});

it.each([
  ...[400, 401, 403, 404, 408, 409, 415, 429, 500].map((status) => new ApiError({ status })),
  new InvalidResponseError(200, undefined),
  new RequestAbortedError('cancelled'),
  new Error('programming error'),
])('does not retry a query after $message', async (error) => {
  expect(await attemptsFor(error)).toBe(1);
});

it('waits at least as long as Retry-After asks', async () => {
  const error = new ApiError({ status: 503, code: 'SERVICE_BUSY', retryAfterSeconds: 5 });
  const queryFn = vi.fn().mockRejectedValueOnce(error).mockResolvedValue('ok');
  const result = queryClient.fetchQuery({ queryKey: ['x'], queryFn, retry: retryOption() });

  await vi.advanceTimersByTimeAsync(4_900);
  expect(queryFn).toHaveBeenCalledTimes(1);

  await vi.advanceTimersByTimeAsync(200);
  await expect(result).resolves.toBe('ok');
  expect(queryFn).toHaveBeenCalledTimes(2);
});

it('never retries a mutation', async () => {
  const mutationFn = vi.fn(() => Promise.reject(new NetworkError('offline')));
  const mutation = queryClient
    .getMutationCache()
    .build(queryClient, queryClient.defaultMutationOptions({ mutationFn }));

  const failed = expect(mutation.execute(undefined)).rejects.toBeInstanceOf(NetworkError);
  await vi.runAllTimersAsync();
  await failed;

  expect(mutationFn).toHaveBeenCalledTimes(1);
});

it('creates independent clients', () => {
  queryClient.setQueryData(['x'], 'cached');

  expect(createQueryClient().getQueryData(['x'])).toBeUndefined();
});
