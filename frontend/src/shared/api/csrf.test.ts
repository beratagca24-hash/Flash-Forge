import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import {
  deferred,
  deleteCsrfCookie,
  type FakeBackend,
  installFakeBackend,
  json,
  problem,
  setCsrfCookie,
} from '../../../tests/fakeBackend';
import { apiRequest, refreshCsrfToken } from './client';
import { NetworkError, RequestAbortedError, RequestTimeoutError } from './errors';
import { onSessionEnded, startNewSession } from './sessionEvents';

let backend: FakeBackend;

beforeEach(() => {
  backend = installFakeBackend();
  backend.always('GET /x', () => json({}));
});

afterEach(() => backend.uninstall());

const csrfRejected = () => problem(403, 'CSRF_TOKEN_INVALID');
const tokensSentTo = (route: string) =>
  backend.to(route).map(({ headers }) => headers.get('X-XSRF-TOKEN'));

describe('CSRF header', () => {
  it.each(['POST', 'PUT', 'PATCH', 'DELETE'] as const)('is sent with %s', async (method) => {
    setCsrfCookie('current');
    backend.always(`${method} /x`, () => json({}));

    await apiRequest('/x', { method, headers: { 'x-xsrf-token': 'from-caller' } });

    expect(tokensSentTo(`${method} /x`)).toEqual(['current']);
    expect(backend.to('GET /auth/csrf')).toHaveLength(0);
  });

  it('is never sent with GET, not even when the caller sets it', async () => {
    setCsrfCookie('current');

    await apiRequest('/x', { headers: { 'X-XSRF-TOKEN': 'from-caller' } });

    expect(tokensSentTo('GET /x')).toEqual([null]);
  });

  it('uses the token that is current when the request is sent', async () => {
    backend.always('POST /x', () => json({}));
    setCsrfCookie('first');
    await apiRequest('/x', { method: 'POST' });
    setCsrfCookie('second');
    await apiRequest('/x', { method: 'POST' });

    expect(tokensSentTo('POST /x')).toEqual(['first', 'second']);
  });

  it('fetches a missing token first, once for concurrent requests', async () => {
    backend.always('POST /x', () => json({}));

    await Promise.all([
      apiRequest('/x', { method: 'POST' }),
      apiRequest('/x', { method: 'POST' }),
      refreshCsrfToken(),
    ]);

    expect(backend.requests.map(({ route }) => route)).toEqual([
      'GET /auth/csrf',
      'POST /x',
      'POST /x',
    ]);
    expect(tokensSentTo('POST /x')).toEqual(['token-1', 'token-1']);
  });

  it('does not send the write when the missing token cannot be fetched', async () => {
    backend.once('GET /auth/csrf', () => Promise.reject(new TypeError('Failed to fetch')));

    await expect(apiRequest('/x', { method: 'POST' })).rejects.toBeInstanceOf(NetworkError);
    expect(backend.to('POST /x')).toHaveLength(0);
  });
});

describe('403 CSRF_TOKEN_INVALID', () => {
  it('repeats the identical request once with a fresh token', async () => {
    setCsrfCookie('stale');
    backend.once('POST /x', () => {
      deleteCsrfCookie();
      return csrfRejected();
    });
    backend.once('POST /x', () => json({ ok: true }));

    await expect(
      apiRequest('/x', {
        method: 'POST',
        body: { quantity: 1 },
        headers: { 'Idempotency-Key': 'key-1' },
      }),
    ).resolves.toEqual({ ok: true });

    const [first, second] = backend.to('POST /x');
    expect(backend.to('POST /x')).toHaveLength(2);
    expect(second?.body).toBe('{"quantity":1}');
    expect(second?.body).toBe(first?.body);
    expect(second?.headers.get('Idempotency-Key')).toBe('key-1');
    expect(tokensSentTo('POST /x')).toEqual(['stale', 'token-1']);
  });

  it('reports the second rejection instead of trying again', async () => {
    setCsrfCookie('stale');
    backend.always('POST /x', csrfRejected);

    await expect(apiRequest('/x', { method: 'POST' })).rejects.toMatchObject({
      status: 403,
      code: 'CSRF_TOKEN_INVALID',
    });
    expect(backend.to('POST /x')).toHaveLength(2);
    expect(backend.to('GET /auth/csrf')).toHaveLength(1);
  });

  it.each([
    [403, 'ACCESS_DENIED'],
    [401, 'AUTHENTICATION_REQUIRED'],
    [503, 'SERVICE_BUSY'],
  ])('is the only reason to repeat a write, not %s %s', async (status, code) => {
    setCsrfCookie('current');
    backend.always('POST /x', () => problem(status, code));

    await expect(apiRequest('/x', { method: 'POST' })).rejects.toMatchObject({ code });
    expect(backend.to('POST /x')).toHaveLength(1);
    expect(backend.to('GET /auth/csrf')).toHaveLength(0);
  });

  it('is refreshed once for requests that fail together', async () => {
    setCsrfCookie('stale');
    const refresh = deferred<Response>();
    backend.once('GET /auth/csrf', () => refresh.promise);
    backend.once('POST /x', csrfRejected);
    backend.once('POST /x', csrfRejected);
    backend.always('POST /x', () => json({}));

    const writes = Promise.all([
      apiRequest('/x', { method: 'POST' }),
      apiRequest('/x', { method: 'POST' }),
    ]);
    await vi.waitFor(() => expect(backend.to('GET /auth/csrf')).toHaveLength(1));
    refresh.resolve(new Response(null, { status: 204 }));
    await writes;

    expect(backend.to('GET /auth/csrf')).toHaveLength(1);
    expect(backend.to('POST /x')).toHaveLength(4);
  });
});

describe('limits while the token is refreshed', () => {
  it('stops one caller without failing the shared refresh', async () => {
    const refresh = deferred<Response>();
    backend.once('GET /auth/csrf', () => refresh.promise);
    backend.always('POST /x', () => json({ ok: true }));
    const controller = new AbortController();

    const cancelled = apiRequest('/x', { method: 'POST', signal: controller.signal });
    const patient = apiRequest('/x', { method: 'POST' });
    controller.abort();
    await expect(cancelled).rejects.toBeInstanceOf(RequestAbortedError);

    setCsrfCookie('fresh');
    refresh.resolve(new Response(null, { status: 204 }));
    await expect(patient).resolves.toEqual({ ok: true });
    expect(backend.to('POST /x')).toHaveLength(1);
  });

  it('counts the refresh towards the timeout', async () => {
    const refresh = deferred<Response>();
    backend.once('GET /auth/csrf', () => refresh.promise);

    await expect(apiRequest('/x', { method: 'POST', timeoutMs: 20 })).rejects.toBeInstanceOf(
      RequestTimeoutError,
    );
    expect(backend.to('POST /x')).toHaveLength(0);
    refresh.resolve(new Response(null, { status: 204 }));
  });
});

describe('end of the session', () => {
  const listener = vi.fn();
  let unsubscribe: () => void;

  beforeEach(() => {
    listener.mockReset();
    unsubscribe = onSessionEnded(listener);
  });

  afterEach(() => unsubscribe());

  it.each([
    [401, 'AUTHENTICATION_REQUIRED', 1],
    [401, 'INVALID_CREDENTIALS', 0],
    [403, 'ACCESS_DENIED', 0],
    [503, 'SERVICE_BUSY', 0],
  ])('after %s %s is reported %s times', async (status, code, times) => {
    backend.always('GET /x', () => problem(status, code));

    await expect(apiRequest('/x')).rejects.toMatchObject({ code });
    expect(listener).toHaveBeenCalledTimes(times);
  });

  it('is not reported by a late 401 of an earlier session', async () => {
    const late = deferred<Response>();
    backend.once('GET /x', () => late.promise);

    const request = apiRequest('/x');
    startNewSession();
    late.resolve(problem(401, 'AUTHENTICATION_REQUIRED'));

    await expect(request).rejects.toMatchObject({ status: 401 });
    expect(listener).not.toHaveBeenCalled();
  });
});
