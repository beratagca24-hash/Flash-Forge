import {
  ApiError,
  InvalidResponseError,
  NetworkError,
  RequestAbortedError,
  RequestTimeoutError,
} from './errors';

const API_BASE_PATH = '/api/v1';
const DEFAULT_TIMEOUT_MS = 10_000;

export interface ApiRequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  /** Sent as JSON. */
  body?: unknown;
  headers?: Record<string, string>;
  signal?: AbortSignal | undefined;
  timeoutMs?: number;
}

/**
 * Calls the backend and returns the parsed JSON body, or undefined for 204 No Content.
 *
 * @param path path below /api/v1, for example "/products?page=0"
 * @throws ApiError, InvalidResponseError, NetworkError, RequestTimeoutError or RequestAbortedError
 */
export async function apiRequest<T>(path: string, options: ApiRequestOptions = {}): Promise<T> {
  return (await sendOnce(resolveApiUrl(path), options)) as T;
}

/** One HTTP exchange. The timeout covers the response body as well. */
async function sendOnce(url: string, options: ApiRequestOptions): Promise<unknown> {
  const { method = 'GET', body, signal, timeoutMs = DEFAULT_TIMEOUT_MS } = options;

  const headers = new Headers(options.headers);
  headers.set('Accept', 'application/json, application/problem+json');
  if (body !== undefined) {
    headers.set('Content-Type', 'application/json');
  }

  const timeoutSignal = AbortSignal.timeout(timeoutMs);
  const init: RequestInit = {
    method,
    headers,
    credentials: 'same-origin',
    signal: signal ? AbortSignal.any([signal, timeoutSignal]) : timeoutSignal,
  };
  if (body !== undefined) {
    init.body = JSON.stringify(body);
  }

  let response: Response;
  let text: string;
  try {
    response = await fetch(url, init);
    text = await response.text();
  } catch (cause) {
    if (signal?.aborted) {
      throw new RequestAbortedError('API request was cancelled', { cause });
    }
    if (timeoutSignal.aborted) {
      throw new RequestTimeoutError(`API request timed out after ${timeoutMs} ms`, { cause });
    }
    throw new NetworkError('API request got no complete response', { cause });
  }

  if (!response.ok) {
    throw toApiError(response, text);
  }
  if (response.status === 204) {
    return undefined;
  }
  try {
    return JSON.parse(text) as unknown;
  } catch (cause) {
    throw new InvalidResponseError(response.status, correlationIdHeader(response), { cause });
  }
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
