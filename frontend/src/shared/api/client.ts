import { readCsrfToken } from './csrfToken';
import {
  ApiError,
  InvalidResponseError,
  type KnownApiErrorCode,
  NetworkError,
  RequestAbortedError,
  RequestTimeoutError,
} from './errors';
import { serverClock } from './serverClock';
import { getCurrentSession, reportSessionEnded } from './sessionEvents';

const API_BASE_PATH = '/api/v1';
const DEFAULT_TIMEOUT_MS = 10_000;
const CSRF_HEADER = 'X-XSRF-TOKEN';

export interface ApiRequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  /** Sent as JSON. */
  body?: unknown;
  /** Additional headers. The CSRF header is managed here and cannot be set by callers. */
  headers?: Record<string, string>;
  signal?: AbortSignal | undefined;
  /** Limit for the whole call, including a CSRF token refresh and the repeated request. */
  timeoutMs?: number;
  /**
   * Whether 401 AUTHENTICATION_REQUIRED ends the session of the application (default). Only the
   * session code itself, which handles that answer on its own, turns this off.
   */
  endsSessionOn401?: boolean;
}

interface PreparedRequest {
  url: string;
  method: string;
  headers: Headers;
  body: string | undefined;
}

export interface ApiAnswer<T> {
  body: T;
  headers: Headers;
}

/**
 * Calls the backend and returns the parsed JSON body, or undefined for 204 No Content.
 *
 * @param path path below /api/v1, for example "/products?page=0"
 * @throws ApiError, InvalidResponseError, NetworkError, RequestTimeoutError or RequestAbortedError
 */
export async function apiRequest<T>(path: string, options: ApiRequestOptions = {}): Promise<T> {
  return (await apiRequestWithHeaders<T>(path, options)).body;
}

/** The same with the headers of the answer, for example Idempotent-Replayed. */
export async function apiRequestWithHeaders<T>(
  path: string,
  options: ApiRequestOptions = {},
): Promise<ApiAnswer<T>> {
  const { signal, timeoutMs = DEFAULT_TIMEOUT_MS, endsSessionOn401 = true } = options;
  const request = prepareRequest(path, options);
  const limits = new RequestLimits(signal, timeoutMs);
  const session = getCurrentSession();
  try {
    const send = request.method === 'GET' ? sendOnce : sendWrite;
    return (await send(request, limits)) as ApiAnswer<T>;
  } catch (error) {
    if (endsSessionOn401 && hasCode(error, 401, 'AUTHENTICATION_REQUIRED')) {
      reportSessionEnded(session);
    }
    throw error;
  }
}

let pendingRefresh: Promise<void> | undefined;

/** Lets the backend set the CSRF cookie. Concurrent callers share one request. */
export function refreshCsrfToken(): Promise<void> {
  pendingRefresh ??= apiRequest<void>('/auth/csrf').finally(() => {
    pendingRefresh = undefined;
  });
  return pendingRefresh;
}

/**
 * Sends a state-changing request with the CSRF token. When the backend rejects the token, which it
 * does before processing anything, the token is refreshed and the same request repeated, once.
 */
async function sendWrite(
  request: PreparedRequest,
  limits: RequestLimits,
): Promise<ApiAnswer<unknown>> {
  if (readCsrfToken() === undefined) {
    await limits.apply(refreshCsrfToken());
  }
  try {
    return await sendOnce(request, limits);
  } catch (error) {
    if (!hasCode(error, 403, 'CSRF_TOKEN_INVALID')) {
      throw error;
    }
  }
  await limits.apply(refreshCsrfToken());
  return sendOnce(request, limits);
}

/** One HTTP exchange. The limits cover the response body as well. */
async function sendOnce(
  request: PreparedRequest,
  limits: RequestLimits,
): Promise<ApiAnswer<unknown>> {
  const headers = new Headers(request.headers);
  const csrfToken = request.method === 'GET' ? undefined : readCsrfToken();
  if (csrfToken !== undefined) {
    headers.set(CSRF_HEADER, csrfToken);
  }
  const init: RequestInit = {
    method: request.method,
    headers,
    credentials: 'same-origin',
    signal: limits.signal,
  };
  if (request.body !== undefined) {
    init.body = request.body;
  }

  let response: Response;
  let text: string;
  const sentAt = Date.now();
  try {
    response = await fetch(request.url, init);
    serverClock.synchronize(response.headers.get('Date'), sentAt);
    text = await response.text();
  } catch (cause) {
    limits.throwIfReached(cause);
    throw new NetworkError('API request got no complete response', { cause });
  }

  if (!response.ok) {
    throw toApiError(response, text);
  }
  const { headers: answerHeaders } = response;
  if (response.status === 204) {
    return { body: undefined, headers: answerHeaders };
  }
  try {
    return { body: JSON.parse(text) as unknown, headers: answerHeaders };
  } catch (cause) {
    throw new InvalidResponseError(response.status, correlationIdHeader(response), { cause });
  }
}

/** Cancellation by the caller and the timeout of one API call. */
class RequestLimits {
  readonly signal: AbortSignal;
  private readonly callerSignal: AbortSignal | undefined;
  private readonly timeoutMs: number;

  constructor(callerSignal: AbortSignal | undefined, timeoutMs: number) {
    const timeoutSignal = AbortSignal.timeout(timeoutMs);
    this.signal = callerSignal ? AbortSignal.any([callerSignal, timeoutSignal]) : timeoutSignal;
    this.callerSignal = callerSignal;
    this.timeoutMs = timeoutMs;
  }

  throwIfReached(cause?: unknown): void {
    if (this.callerSignal?.aborted) {
      throw new RequestAbortedError('API request was cancelled', { cause });
    }
    if (this.signal.aborted) {
      throw new RequestTimeoutError(`API request timed out after ${this.timeoutMs} ms`, { cause });
    }
  }

  /** Waits for shared work, which goes on for the others when this call reaches a limit. */
  async apply(work: Promise<void>): Promise<void> {
    let stopWaiting: () => void = () => undefined;
    const limitReached = new Promise<void>((resolve) => {
      stopWaiting = resolve;
    });
    this.signal.addEventListener('abort', stopWaiting);
    if (this.signal.aborted) {
      stopWaiting();
    }
    try {
      await Promise.race([work, limitReached]);
      this.throwIfReached();
    } finally {
      this.signal.removeEventListener('abort', stopWaiting);
    }
  }
}

function prepareRequest(path: string, options: ApiRequestOptions): PreparedRequest {
  const headers = new Headers(options.headers);
  headers.delete(CSRF_HEADER);
  headers.set('Accept', 'application/json, application/problem+json');
  if (options.body !== undefined) {
    headers.set('Content-Type', 'application/json');
  }
  return {
    url: resolveApiUrl(path),
    method: options.method ?? 'GET',
    headers,
    body: options.body === undefined ? undefined : JSON.stringify(options.body),
  };
}

function hasCode(error: unknown, status: number, code: KnownApiErrorCode): boolean {
  return error instanceof ApiError && error.status === status && error.code === code;
}

/** Only paths below /api/v1 on this origin are allowed, so cookies and headers cannot leak. */
function resolveApiUrl(path: string): string {
  const url = new URL(API_BASE_PATH + path, window.location.origin);
  const isApiPath =
    /^\/(?![/\\])/.test(path) &&
    url.origin === window.location.origin &&
    url.pathname.startsWith(`${API_BASE_PATH}/`);
  if (!isApiPath) {
    throw new TypeError(`Not a relative API path: ${path}`);
  }
  return url.pathname + url.search;
}

function toApiError(response: Response, text: string): ApiError {
  const problem = parseProblem(response, text);
  return new ApiError({
    status: response.status,
    code: nonEmptyString(problem?.code),
    title: nonEmptyString(problem?.title),
    detail: nonEmptyString(problem?.detail),
    correlationId: nonEmptyString(problem?.correlationId) ?? correlationIdHeader(response),
    retryAfterSeconds: parseRetryAfter(response),
  });
}

function parseProblem(response: Response, text: string): Record<string, unknown> | undefined {
  const mediaType = response.headers.get('Content-Type')?.split(';')[0]?.trim().toLowerCase();
  if (mediaType !== 'application/problem+json') {
    return undefined;
  }
  try {
    const parsed: unknown = JSON.parse(text);
    return typeof parsed === 'object' && parsed !== null
      ? (parsed as Record<string, unknown>)
      : undefined;
  } catch {
    return undefined;
  }
}

function correlationIdHeader(response: Response): string | undefined {
  return nonEmptyString(response.headers.get('X-Correlation-ID'));
}

/** The API sends seconds; the HTTP date form is ignored. */
function parseRetryAfter(response: Response): number | undefined {
  const value = response.headers.get('Retry-After');
  return value !== null && /^\d+$/.test(value) ? Number(value) : undefined;
}

function nonEmptyString(value: unknown): string | undefined {
  return typeof value === 'string' && value !== '' ? value : undefined;
}
