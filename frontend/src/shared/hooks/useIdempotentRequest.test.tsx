import { QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook } from '@testing-library/react';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import {
  deferred,
  type FakeBackend,
  installFakeBackend,
  json,
  problem,
  setCsrfCookie,
} from '../../../tests/fakeBackend';
import { createQueryClient } from '../api/queryClient';
import { startNewSession } from '../api/sessionEvents';
import { useIdempotentRequest } from './useIdempotentRequest';

const ROUTE = 'POST /reservations';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

interface Content {
  quantity: number;
}

let backend: FakeBackend;
const onSuccess = vi.fn();

beforeEach(() => {
  vi.useFakeTimers();
  backend = installFakeBackend();
  // With a token present, a write is a single request.
  setCsrfCookie('token');
});

afterEach(() => {
  backend.uninstall();
  vi.restoreAllMocks();
  vi.useRealTimers();
  onSuccess.mockReset();
});

function renderRequest() {
  const queryClient = createQueryClient();
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
  );
  const { result } = renderHook(
    () =>
      useIdempotentRequest<Content, { id: string }>({
        request: (body) => ({ path: '/reservations', body }),
        onSuccess,
      }),
    { wrapper },
  );
  return result;
}

const pass = (milliseconds: number) => act(() => vi.advanceTimersByTimeAsync(milliseconds));
const settle = () => pass(60_000);
const keys = () =>
  backend.to(ROUTE).map((request) => request.headers.get('Idempotency-Key') ?? '(none)');
const created = () => json({ id: 'r1' }, 201);
const lost = () => Promise.reject(new TypeError('connection reset'));

describe('useIdempotentRequest', () => {
  it('sends a UUID as the key and reports the answer', async () => {
    backend.always(ROUTE, created);
    const request = renderRequest();

    act(() => request.current.submit({ quantity: 1 }));
    await settle();

    expect(keys()).toEqual([expect.stringMatching(UUID)]);
    expect(backend.to(ROUTE)[0]?.body).toBe('{"quantity":1}');
    expect(request.current.data).toEqual({ result: { id: 'r1' }, isReplayed: false });
    expect(onSuccess).toHaveBeenCalledExactlyOnceWith({ id: 'r1' }, { quantity: 1 });
  });

  it.each([
    ['a lost connection', lost],
    ['a busy server', () => problem(503, 'SERVICE_BUSY')],
    ['a proxy without the server', () => new Response('<html>', { status: 502 })],
    ['an unreadable success', () => new Response('{"id"', { status: 201 })],
  ])('repeats after %s with the same key', async (_what, failure) => {
    backend.once(ROUTE, failure);
    backend.once(ROUTE, failure);
    backend.once(ROUTE, created);
    const request = renderRequest();

    act(() => request.current.submit({ quantity: 1 }));
    await settle();

    expect(request.current.isSuccess).toBe(true);
    expect(keys()).toHaveLength(3);
    expect(new Set(keys()).size).toBe(1);
  });

  it('repeats after a timeout with the same key', async () => {
    // The fake timers do not reach the clock of AbortSignal.timeout.
    vi.spyOn(AbortSignal, 'timeout').mockImplementation((milliseconds) => {
      const controller = new AbortController();
      setTimeout(() => controller.abort(new DOMException('late', 'TimeoutError')), milliseconds);
      return controller.signal;
    });
    backend.once(ROUTE, () => deferred<Response>().promise);
    backend.once(ROUTE, created);
    const request = renderRequest();

    act(() => request.current.submit({ quantity: 1 }));
    await settle();

    expect(request.current.isSuccess).toBe(true);
    expect(new Set(keys()).size).toBe(1);
    expect(keys()).toHaveLength(2);
  });

  it('waits as long as the server asks for, and says why', async () => {
    backend.once(ROUTE, () => problem(503, 'SERVICE_BUSY', { 'Retry-After': '5' }));
    backend.once(ROUTE, created);
    const request = renderRequest();

    act(() => request.current.submit({ quantity: 1 }));
    await pass(4_900);
    expect(keys()).toHaveLength(1);
    expect(request.current.repeatReason).toMatchObject({ code: 'SERVICE_BUSY' });
    await pass(200);

    expect(keys()).toHaveLength(2);
    expect(request.current.repeatReason).toBeNull();
  });

  it('counts a replayed answer as a success', async () => {
    backend.once(ROUTE, () => {
      const answer = created();
      answer.headers.set('Idempotent-Replayed', 'true');
      return answer;
    });
    const request = renderRequest();

    act(() => request.current.submit({ quantity: 1 }));
    await settle();

    expect(request.current.data).toEqual({ result: { id: 'r1' }, isReplayed: true });
    expect(onSuccess).toHaveBeenCalledOnce();
  });

  it('gives up after two repetitions; the same content then goes with the same key', async () => {
    backend.always(ROUTE, lost);
    const request = renderRequest();
    act(() => request.current.submit({ quantity: 1 }));
    await settle();
    expect(keys()).toHaveLength(3);
    expect(request.current.isOutcomeUnknown).toBe(true);
    expect(request.current.isPending).toBe(false);

    backend.always(ROUTE, created);
    act(() => request.current.submit({ quantity: 1 }));
    await settle();

    expect(request.current.isSuccess).toBe(true);
    expect(request.current.isOutcomeUnknown).toBe(false);
    expect(keys()).toHaveLength(4);
    expect(new Set(keys()).size).toBe(1);
  });

  it('gives other content a new key, also after an unknown outcome', async () => {
    backend.always(ROUTE, lost);
    const request = renderRequest();
    act(() => request.current.submit({ quantity: 1 }));
    await settle();

    backend.always(ROUTE, created);
    act(() => request.current.submit({ quantity: 2 }));
    await settle();

    expect(new Set(keys()).size).toBe(2);
    expect(keys()[3]).not.toBe(keys()[0]);
  });

  it('gives the same content a new key once the first action is done', async () => {
    backend.always(ROUTE, created);
    const request = renderRequest();
    act(() => request.current.submit({ quantity: 1 }));
    await settle();
    act(() => request.current.submit({ quantity: 1 }));
    await settle();

    expect(new Set(keys()).size).toBe(2);
  });

  it('does not repeat a refusal; the next try is a new action', async () => {
    backend.once(ROUTE, () => problem(409, 'INSUFFICIENT_STOCK'));
    backend.once(ROUTE, created);
    const request = renderRequest();
    act(() => request.current.submit({ quantity: 1 }));
    await settle();
    expect(keys()).toHaveLength(1);
    expect(request.current.error).toMatchObject({ code: 'INSUFFICIENT_STOCK' });
    expect(request.current.isOutcomeUnknown).toBe(false);

    act(() => request.current.submit({ quantity: 1 }));
    await settle();

    expect(new Set(keys()).size).toBe(2);
  });

  it('keeps the key when only the request was refused, because an earlier one may have worked', async () => {
    backend.once(ROUTE, lost);
    backend.once(ROUTE, () => problem(401, 'AUTHENTICATION_REQUIRED'));
    backend.once(ROUTE, created);
    const request = renderRequest();
    act(() => request.current.submit({ quantity: 1 }));
    await settle();
    expect(request.current.error).toMatchObject({ status: 401 });

    act(() => request.current.submit({ quantity: 1 }));
    await settle();

    expect(keys()).toHaveLength(3);
    expect(new Set(keys()).size).toBe(1);
  });

  it('sends a double click once', async () => {
    const answer = deferred<Response>();
    backend.once(ROUTE, () => answer.promise);
    const request = renderRequest();

    act(() => {
      request.current.submit({ quantity: 1 });
      request.current.submit({ quantity: 1 });
    });
    await pass(100);
    expect(request.current.isPending).toBe(true);
    act(() => request.current.submit({ quantity: 1 }));
    answer.resolve(created());
    await settle();

    expect(keys()).toHaveLength(1);
    expect(onSuccess).toHaveBeenCalledOnce();
  });

  it('is not repeated for another user', async () => {
    backend.once(ROUTE, lost);
    const request = renderRequest();
    act(() => request.current.submit({ quantity: 1 }));
    await pass(500);

    startNewSession();
    await settle();

    expect(keys()).toHaveLength(1);
    expect(onSuccess).not.toHaveBeenCalled();
  });
});
