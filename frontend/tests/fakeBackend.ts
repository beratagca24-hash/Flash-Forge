import { vi } from 'vitest';

export const PASSWORD = 'dogru-parola-123';
export const ADMIN = {
  id: 'a1',
  email: 'admin@example.test',
  displayName: 'Ada Admin',
  role: 'ADMIN',
};
export const CUSTOMER = {
  id: 'c1',
  email: 'musteri@example.test',
  displayName: 'Mert Müşteri',
  role: 'CUSTOMER',
};

export interface RecordedRequest {
  route: string;
  headers: Headers;
  body: string | undefined;
}

type Handler = (request: RecordedRequest) => Response | Promise<Response>;

export function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

export function problem(status: number, code: string, headers: Record<string, string> = {}) {
  return new Response(JSON.stringify({ status, code, correlationId: 'corr-1' }), {
    status,
    headers: { 'Content-Type': 'application/problem+json', ...headers },
  });
}

/** One page of a list, as the API sends it. By default the items are the whole list. */
export function pageOf(items: unknown[], { page = 0, totalPages = items.length > 0 ? 1 : 0 } = {}) {
  const size = Math.max(items.length, 1);
  return { items, page, size, totalElements: totalPages * size, totalPages };
}

function withoutQuery(route: string) {
  return route.split('?')[0] ?? route;
}

export function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((r) => {
    resolve = r;
  });
  return { promise, resolve };
}

export function setCsrfCookie(value: string) {
  document.cookie = `XSRF-TOKEN=${value}; path=/`;
}

export function deleteCsrfCookie() {
  document.cookie = 'XSRF-TOKEN=; path=/; max-age=0';
}

/**
 * Replaces fetch by the authentication endpoints of ApiSpecification.md §3: writes need the CSRF
 * header to equal the cookie, and login and logout drop the token. As in the backend, the CSRF
 * check comes first, also for requests that a test answers itself.
 */
export function installFakeBackend() {
  let tokenNumber = 0;
  const requests: RecordedRequest[] = [];
  const once = new Map<string, Handler[]>();
  const always = new Map<string, Handler>();

  const backend = {
    /** The user of the session cookie; null without a session. */
    user: null as object | null,
    /** The user that a login with PASSWORD opens a session for. */
    account: CUSTOMER as object,
    requests,
    /**
     * Answers the next request to the route, e.g. "POST /auth/login", in the given way. A route
     * without a query string stands for every query, unless there is an answer for that query.
     */
    once(route: string, handler: Handler) {
      once.set(route, [...(once.get(route) ?? []), handler]);
    },
    always(route: string, handler: Handler) {
      always.set(route, handler);
    },
    to(route: string) {
      return requests.filter((request) => request.route === route);
    },
    /** The query strings of the requests to a path, e.g. "GET /products", in their order. */
    queriesTo(route: string) {
      return requests
        .filter((request) => withoutQuery(request.route) === route)
        .map((request) => new URLSearchParams(request.route.split('?')[1]));
    },
    uninstall() {
      vi.unstubAllGlobals();
      deleteCsrfCookie();
    },
  };

  const defaults: Record<string, Handler> = {
    'GET /auth/csrf': () => {
      if (!document.cookie.includes('XSRF-TOKEN=')) {
        tokenNumber += 1;
        setCsrfCookie(`token-${tokenNumber}`);
      }
      return new Response(null, { status: 204 });
    },
    'GET /auth/me': () =>
      backend.user ? json(backend.user) : problem(401, 'AUTHENTICATION_REQUIRED'),
    'POST /auth/login': ({ body }) => {
      const { password } = JSON.parse(body ?? '{}') as { password?: string };
      if (password !== PASSWORD) {
        return problem(401, 'INVALID_CREDENTIALS');
      }
      backend.user = backend.account;
      deleteCsrfCookie();
      return json(backend.user);
    },
    'POST /auth/logout': () => {
      if (!backend.user) {
        return problem(401, 'AUTHENTICATION_REQUIRED');
      }
      backend.user = null;
      deleteCsrfCookie();
      return new Response(null, { status: 204 });
    },
    'GET /campaigns/active': () => json(pageOf([])),
    'GET /products': () => json(pageOf([])),
    'GET /orders': () => json(pageOf([])),
    'GET /admin/campaigns': () => json(pageOf([])),
    'GET /admin/inventory': () => json(pageOf([])),
    'GET /admin/reservations': () => json(pageOf([])),
    'GET /admin/orders': () => json(pageOf([])),
    'GET /admin/payments': () => json(pageOf([])),
    'GET /admin/events': () => json(pageOf([])),
  };

  function answer(request: RecordedRequest): Response | Promise<Response> {
    const token = request.headers.get('X-XSRF-TOKEN');
    if (
      !request.route.startsWith('GET ') &&
      (!token || !document.cookie.split('; ').includes(`XSRF-TOKEN=${token}`))
    ) {
      return problem(403, 'CSRF_TOKEN_INVALID');
    }
    const path = withoutQuery(request.route);
    const handler =
      once.get(request.route)?.shift() ??
      once.get(path)?.shift() ??
      always.get(request.route) ??
      always.get(path) ??
      defaults[path];
    return handler?.(request) ?? problem(404, 'RESOURCE_NOT_FOUND');
  }

  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    const request: RecordedRequest = {
      route: `${init.method} ${url.replace('/api/v1', '')}`,
      headers: new Headers(init.headers),
      body: init.body as string | undefined,
    };
    requests.push(request);
    const signal = init.signal;
    const aborted = new Promise<never>((_resolve, reject) => {
      signal?.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')));
    });
    return Promise.race([answer(request), aborted]);
  });

  return backend;
}

export type FakeBackend = ReturnType<typeof installFakeBackend>;
