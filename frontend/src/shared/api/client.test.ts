import { afterEach, beforeEach, describe, expect, expectTypeOf, it, vi } from 'vitest';

import { deleteCsrfCookie, setCsrfCookie } from '../../../tests/fakeBackend';
import { apiRequest, apiRequestWithHeaders } from './client';
import {
  ApiError,
  InvalidResponseError,
  NetworkError,
  RequestAbortedError,
  RequestTimeoutError,
} from './errors';
import { serverClock } from './serverClock';
import type { DecimalString, Money } from './types';

const fetchMock = vi.fn<typeof fetch>();

beforeEach(() => {
  vi.stubGlobal('fetch', fetchMock);
  // With a token present, a write is a single request; csrf.test.ts covers the rest.
  setCsrfCookie('token');
});

afterEach(() => {
  vi.unstubAllGlobals();
  fetchMock.mockReset();
  deleteCsrfCookie();
});

function jsonResponse(body: unknown, init: ResponseInit = {}) {
  return new Response(JSON.stringify(body), {
    ...init,
    headers: { 'Content-Type': 'application/json', ...init.headers },
  });
}

function problemResponse(status: number, body: string, headers: Record<string, string> = {}) {
  return new Response(body, {
    status,
    headers: { 'Content-Type': 'application/problem+json', ...headers },
  });
}

/** Never answers; rejects like the browser when the request's signal aborts. */
function hangingFetch(): typeof fetch {
  return (_url, init) =>
    new Promise((_resolve, reject) => {
      const signal = init?.signal;
      const rejectAborted = () => reject(new DOMException('aborted', 'AbortError'));
      if (signal?.aborted) {
        rejectAborted();
      }
      signal?.addEventListener('abort', rejectAborted);
    });
}

function sentRequest() {
  const [url, init] = fetchMock.mock.calls[0] ?? [];
  return { url, init, headers: new Headers(init?.headers) };
}

async function failureOf(request: Promise<unknown>): Promise<unknown> {
  try {
    await request;
  } catch (error) {
    return error;
  }
  throw new Error('Expected the request to fail');
}

describe('requests', () => {
  it('sends a same-origin GET below /api/v1 and returns the JSON body', async () => {
    fetchMock.mockResolvedValue(jsonResponse({ id: 'p1' }));

    await expect(apiRequest('/products?page=0&size=20')).resolves.toEqual({ id: 'p1' });

    const { url, init, headers } = sentRequest();
    expect(url).toBe('/api/v1/products?page=0&size=20');
    expect(init).toMatchObject({ method: 'GET', credentials: 'same-origin' });
    expect(init?.body).toBeUndefined();
    expect(headers.get('Accept')).toBe('application/json, application/problem+json');
    expect(headers.has('Content-Type')).toBe(false);
  });

  it('sends the body as JSON and keeps the headers of the caller', async () => {
    fetchMock.mockResolvedValue(jsonResponse({}, { status: 201 }));

    await apiRequest('/reservations', {
      method: 'POST',
      body: { quantity: 1 },
      headers: { 'Idempotency-Key': 'key-1' },
    });

    const { init, headers } = sentRequest();
    expect(init).toMatchObject({ method: 'POST', body: '{"quantity":1}' });
    expect(headers.get('Content-Type')).toBe('application/json');
    expect(headers.get('Idempotency-Key')).toBe('key-1');
  });

  it('returns undefined for 204', async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 204 }));

    await expect(apiRequest('/auth/logout', { method: 'POST' })).resolves.toBeUndefined();
  });

  it('keeps money amounts as strings, including trailing zeros', async () => {
    fetchMock.mockResolvedValue(jsonResponse({ amount: '1299.90', currency: 'TRY' }));

    const price = await apiRequest<Money>('/price');

    expect(price.amount).toBe('1299.90');
    expectTypeOf(price.amount).toEqualTypeOf<DecimalString>();
    expectTypeOf<number>().not.toExtend<DecimalString>();
  });

  it.each([
    'https://evil.example/x',
    '//evil.example/x',
    '/\\evil.example/x',
    'products',
    '',
    '/../../login',
    '/%2e%2e/%2e%2e/login',
  ])('rejects the path "%s" without sending anything', async (path) => {
    await expect(apiRequest(path)).rejects.toThrow(TypeError);
    expect(fetchMock).not.toHaveBeenCalled();
  });
});

describe('the clock of the server', () => {
  const HOUR = 3_600_000;

  /** How far the estimate is ahead of the clock of the device. */
  const lead = () => serverClock.now() - Date.now();
  const inOneHour = () => new Date(Date.now() + HOUR).toUTCString();

  afterEach(() => {
    serverClock.synchronize(new Date().toUTCString(), Date.now());
  });

  it.each([
    ['a successful answer', () => jsonResponse({}, { headers: { Date: inOneHour() } })],
    ['a problem', () => problemResponse(503, '{"code":"SERVICE_BUSY"}', { Date: inOneHour() })],
  ])('is taken from %s', async (_name, response) => {
    expect(Math.abs(lead())).toBeLessThan(2_000);
    fetchMock.mockResolvedValue(response());

    await apiRequest('/x').catch(() => undefined);

    expect(Math.abs(lead() - HOUR)).toBeLessThan(2_000);
  });
});

describe('error responses', () => {
  it('maps a problem document to an ApiError', async () => {
    fetchMock.mockResolvedValue(
      problemResponse(
        409,
        JSON.stringify({
          title: 'Insufficient stock',
          status: 409,
          detail: 'Requested quantity is not available.',
          code: 'INSUFFICIENT_STOCK',
          correlationId: 'body-id',
        }),
        { 'X-Correlation-ID': 'header-id' },
      ),
    );

    const error = await failureOf(apiRequest('/reservations', { method: 'POST', body: {} }));

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({
      status: 409,
      code: 'INSUFFICIENT_STOCK',
      title: 'Insufficient stock',
      detail: 'Requested quantity is not available.',
      correlationId: 'body-id',
      retryAfterSeconds: undefined,
    });
  });

  it('accepts unknown codes and falls back to the correlation ID header', async () => {
    fetchMock.mockResolvedValue(
      problemResponse(400, '{"code":"BRAND_NEW_CODE"}', { 'X-Correlation-ID': 'header-id' }),
    );

    const error = await failureOf(apiRequest('/x'));

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ code: 'BRAND_NEW_CODE', correlationId: 'header-id' });
  });

  it.each([
    ['1', 1],
    ['Wed, 21 Oct 2026 07:28:00 GMT', undefined],
  ])('reads Retry-After "%s" as %s seconds', async (header, expected) => {
    fetchMock.mockResolvedValue(
      problemResponse(503, '{"code":"SERVICE_BUSY"}', { 'Retry-After': header }),
    );

    const error = await failureOf(apiRequest('/x'));

    expect(error).toMatchObject({ code: 'SERVICE_BUSY', retryAfterSeconds: expected });
  });

  it.each([
    ['an HTML page', new Response('<h1>Bad Gateway</h1>', { status: 502 })],
    ['an empty body', new Response(null, { status: 502 })],
    ['malformed problem JSON', problemResponse(502, '{"code":')],
    ['a problem body that is not an object', problemResponse(502, 'null')],
    ['a problem code of the wrong type', problemResponse(502, '{"code":42}')],
  ])('reports %s as an ApiError without a code', async (_name, response) => {
    response.headers.set('X-Correlation-ID', 'header-id');
    fetchMock.mockResolvedValue(response);

    const error = await failureOf(apiRequest('/x'));

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 502, code: undefined, correlationId: 'header-id' });
  });

  it('reports a successful response that is not JSON', async () => {
    fetchMock.mockResolvedValue(new Response('<!doctype html>', { status: 200 }));

    expect(await failureOf(apiRequest('/x'))).toBeInstanceOf(InvalidResponseError);
  });
});

describe('requests without a complete response', () => {
  it('reports a network failure and keeps its cause', async () => {
    const cause = new TypeError('Failed to fetch');
    fetchMock.mockRejectedValue(cause);

    const error = await failureOf(apiRequest('/x'));

    expect(error).toBeInstanceOf(NetworkError);
    expect(error).toMatchObject({ cause });
  });

  it('reports a connection lost while the body is read as a network failure', async () => {
    const body = new ReadableStream({
      start: (controller) => controller.error(new TypeError('terminated')),
    });
    fetchMock.mockResolvedValue(new Response(body));

    expect(await failureOf(apiRequest('/x'))).toBeInstanceOf(NetworkError);
  });

  it('reports a timeout', async () => {
    fetchMock.mockImplementation(hangingFetch());

    expect(await failureOf(apiRequest('/x', { timeoutMs: 10 }))).toBeInstanceOf(
      RequestTimeoutError,
    );
  });

  it('still times out when the caller passes a signal', async () => {
    fetchMock.mockImplementation(hangingFetch());
    const { signal } = new AbortController();

    expect(await failureOf(apiRequest('/x', { signal, timeoutMs: 10 }))).toBeInstanceOf(
      RequestTimeoutError,
    );
  });

  it('reports a cancellation by the caller', async () => {
    fetchMock.mockImplementation(hangingFetch());
    const controller = new AbortController();

    const failure = failureOf(apiRequest('/x', { signal: controller.signal }));
    controller.abort();

    expect(await failure).toBeInstanceOf(RequestAbortedError);
  });
});

describe('apiRequestWithHeaders', () => {
  it('returns the body together with the headers of the answer', async () => {
    fetchMock.mockResolvedValue(
      jsonResponse({ orderId: 'o1' }, { status: 201, headers: { 'Idempotent-Replayed': 'true' } }),
    );

    const answer = await apiRequestWithHeaders<{ orderId: string }>('/orders', {
      method: 'POST',
      body: { reservationId: 'r1' },
      headers: { 'Idempotency-Key': 'key-1' },
    });

    expect(answer.body).toEqual({ orderId: 'o1' });
    expect(answer.headers.get('Idempotent-Replayed')).toBe('true');
    expect(sentRequest().headers.get('Idempotency-Key')).toBe('key-1');
  });
});
