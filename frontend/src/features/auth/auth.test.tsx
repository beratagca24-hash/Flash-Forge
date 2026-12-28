import { focusManager, type QueryClient, useQuery } from '@tanstack/react-query';
import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, type RouteObject } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import {
  ADMIN,
  CUSTOMER,
  deferred,
  type FakeBackend,
  installFakeBackend,
  json,
  PASSWORD,
  problem,
} from '../../../tests/fakeBackend';
import { deepText } from '../../../tests/deepText';
import { AppProviders } from '../../app/providers';
import { routes } from '../../app/router';
import { apiRequest } from '../../shared/api/client';
import { createQueryClient } from '../../shared/api/queryClient';
import { getCurrentSession } from '../../shared/api/sessionEvents';
import { RequireRole } from './components/RequireRole';

let backend: FakeBackend;
let queryClient: QueryClient;
const logged: unknown[][] = [];

beforeEach(() => {
  backend = installFakeBackend();
  queryClient = createQueryClient();
  const { queries, ...others } = queryClient.getDefaultOptions();
  queryClient.setDefaultOptions({ ...others, queries: { ...queries, retryDelay: 1 } });
  vi.spyOn(window, 'scrollTo').mockImplementation(() => undefined);
  logged.length = 0;
  heardByOtherTab = [];
  otherTab = new BroadcastChannel('flashforge-session');
  otherTab.onmessage = ({ data }) => void heardByOtherTab.push(data);
  for (const method of ['log', 'info', 'warn', 'error', 'debug'] as const) {
    vi.spyOn(console, method).mockImplementation((...args: unknown[]) => void logged.push(args));
  }
});

afterEach(() => {
  otherTab.close();
  backend.uninstall();
  vi.restoreAllMocks();
  localStorage.clear();
  sessionStorage.clear();
});

/** Another tab of the same browser, as seen through the channel. */
let otherTab: BroadcastChannel;
let heardByOtherTab: unknown[];

/** Lets messages, requests and React updates that are already due happen. */
const nextTask = () => act(() => new Promise((resolve) => setTimeout(resolve, 50)));

function renderAt(path: string, appRoutes: RouteObject[] = routes) {
  const router = createMemoryRouter(appRoutes, { initialEntries: [path] });
  const { unmount } = render(<AppProviders queryClient={queryClient} router={router} />);
  const address = () => {
    const { pathname, search, hash } = router.state.location;
    return pathname + search + hash;
  };
  return { router, address, unmount };
}

const heading = (name: string) => screen.findByRole('heading', { level: 1, name });
const passwordField = () => screen.getByLabelText<HTMLInputElement>('Parola');

async function submitLogin(password = PASSWORD) {
  await userEvent.type(await screen.findByLabelText('E-posta'), 'kisi@example.test');
  await userEvent.type(passwordField(), password);
  await userEvent.click(screen.getByRole('button', { name: 'Giriş yap' }));
}

/** Everything a script or a later visitor of this browser could still read. */
function everythingKept(address: string) {
  return deepText([
    address,
    document.cookie,
    { ...localStorage },
    { ...sessionStorage },
    logged,
    queryClient
      .getQueryCache()
      .getAll()
      .map(({ queryKey, state }) => [queryKey, state]),
    queryClient
      .getMutationCache()
      .getAll()
      .map(({ state }) => state),
  ]);
}

describe('login', () => {
  it('opens the home page of the role and shows the user', async () => {
    const { address } = renderAt('/login');

    await submitLogin();

    expect(await heading('Aktif kampanyalar')).toBeInTheDocument();
    expect(address()).toBe('/');
    expect(within(screen.getByRole('banner')).getByText('Mert Müşteri')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('main')).toHaveFocus());
  });

  it('returns an admin to the address that asked for the login', async () => {
    backend.account = ADMIN;
    const { address } = renderAt('/admin/dashboard?range=7&x=a%26b#stock');

    await heading('Giriş yap');
    expect(address()).toBe(
      `/login?returnTo=${encodeURIComponent('/admin/dashboard?range=7&x=a%26b#stock')}`,
    );
    await submitLogin();

    expect(await heading('Genel bakış')).toBeInTheDocument();
    expect(address()).toBe('/admin/dashboard?range=7&x=a%26b#stock');
  });

  it.each(['https://evil.example', '//evil.example', '/admin/dashboard'])(
    'sends a customer with the return address %s to the storefront',
    async (returnTo) => {
      const { address } = renderAt(`/login?returnTo=${encodeURIComponent(returnTo)}`);

      await submitLogin();

      expect(await heading('Aktif kampanyalar')).toBeInTheDocument();
      expect(address()).toBe('/');
    },
  );

  it('fetches the CSRF token at the start, before and after the login', async () => {
    renderAt('/login');
    await screen.findByLabelText('E-posta');
    expect(backend.to('GET /auth/csrf')).toHaveLength(1);

    await submitLogin();
    await heading('Aktif kampanyalar');

    const calls = backend.requests.map(({ route }) => route);
    const loginIndex = calls.indexOf('POST /auth/login');
    expect(calls[loginIndex - 1]).toBe('GET /auth/csrf');
    expect(calls.slice(loginIndex + 1)).toContain('GET /auth/csrf');
    expect(document.cookie).toContain('XSRF-TOKEN=token-2');
  });

  it('succeeds even if the token refresh afterwards fails', async () => {
    renderAt('/login');
    await screen.findByLabelText('E-posta');
    backend.once('GET /auth/csrf', () => new Response(null, { status: 204 }));
    backend.once('GET /auth/csrf', () => Promise.reject(new TypeError('Failed to fetch')));

    await submitLogin();

    expect(await heading('Aktif kampanyalar')).toBeInTheDocument();
    expect(screen.queryByText(/ulaşılamadı/)).not.toBeInTheDocument();
  });

  it('gives a generic message for wrong credentials, clears the password and keeps the email', async () => {
    const { address } = renderAt('/login');

    await submitLogin('yanlis-parola');

    expect(await screen.findByText('E-posta veya parola hatalı.')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('E-posta veya parola hatalı.');
    expect(passwordField()).toHaveValue('');
    expect(passwordField()).toHaveFocus();
    expect(screen.getByLabelText('E-posta')).toHaveValue('kisi@example.test');
    expect(address()).toBe('/login');

    await userEvent.type(passwordField(), PASSWORD);
    await userEvent.click(screen.getByRole('button', { name: 'Giriş yap' }));
    expect(await heading('Aktif kampanyalar')).toBeInTheDocument();
  });

  it.each<[string, () => Response | Promise<Response>, RegExp]>([
    ['busy', () => problem(503, 'SERVICE_BUSY'), /Sistem şu anda yoğun/],
    ['unreachable', () => Promise.reject(new TypeError('x')), /Sunucuya ulaşılamadı/],
    ['failing', () => problem(500, 'INTERNAL_ERROR'), /Beklenmeyen.*Destek kodu: corr-1/],
  ])('explains that the server is %s', async (_name, answer, message) => {
    backend.once('POST /auth/login', answer);
    renderAt('/login');

    await submitLogin();

    expect(await screen.findByText(message)).toBeInTheDocument();
    expect(passwordField()).toHaveValue('');
    expect(backend.to('POST /auth/login')).toHaveLength(1);
  });

  it('asks for missing values without calling the server', async () => {
    renderAt('/login');
    await userEvent.click(await screen.findByRole('button', { name: 'Giriş yap' }));

    expect(screen.getByLabelText('E-posta')).toHaveAccessibleDescription(
      'E-posta adresinizi girin.',
    );
    expect(passwordField()).toHaveAccessibleDescription('Parolanızı girin.');
    expect(screen.getByLabelText('E-posta')).toHaveFocus();
    expect(backend.to('POST /auth/login')).toHaveLength(0);
  });

  it('sends the credentials once when submitted twice', async () => {
    const answer = deferred<Response>();
    backend.once('POST /auth/login', () => answer.promise);
    renderAt('/login');
    await submitLogin();

    const button = await screen.findByRole('button', { name: 'Giriş yapılıyor…' });
    expect(button).toHaveAttribute('aria-disabled', 'true');
    await userEvent.click(button);
    await userEvent.type(passwordField(), '{Enter}');
    answer.resolve(json(CUSTOMER));

    await heading('Aktif kampanyalar');
    expect(backend.to('POST /auth/login')).toHaveLength(1);
  });

  it.each([
    ['success', PASSWORD, 'Aktif kampanyalar'],
    ['failure', 'yanlis-parola', 'Giriş yap'],
  ])('leaves no trace of the password after %s', async (_name, password, page) => {
    const { address } = renderAt('/login');

    await submitLogin(password);
    await waitFor(() => expect(backend.to('POST /auth/login')).toHaveLength(1));
    await heading(page);
    await waitFor(() => expect(document.body.innerHTML).not.toContain('Giriş yapılıyor'));

    expect(backend.to('POST /auth/login')[0]?.body).toContain(password);
    expect(everythingKept(address())).not.toContain(password);
    expect(localStorage).toHaveLength(0);
    expect(document.body.innerHTML).not.toContain(password);
  });

  it('has a form that cannot put the password into the URL, and supports password managers', async () => {
    renderAt('/login');

    const email = await screen.findByLabelText<HTMLInputElement>('E-posta');
    await waitFor(() => expect(email).toHaveFocus());
    expect(email.form?.method).toBe('post');
    expect(email).toHaveAttribute('autocomplete', 'username');
    expect(passwordField()).toHaveAttribute('type', 'password');
    expect(passwordField()).toHaveAttribute('autocomplete', 'current-password');
  });

  it('sends a user who is already logged in on', async () => {
    backend.user = ADMIN;
    const { address } = renderAt('/login');

    expect(await heading('Genel bakış')).toBeInTheDocument();
    expect(address()).toBe('/admin/dashboard');
  });

  it('is possible while the session check fails', async () => {
    backend.always('GET /auth/me', () => problem(503, 'SERVICE_BUSY'));
    renderAt('/login');

    await submitLogin();

    expect(await heading('Aktif kampanyalar')).toBeInTheDocument();
  });

  it('is not undone by a late answer to the session check', async () => {
    const late = deferred<Response>();
    backend.once('GET /auth/me', () => problem(503, 'SERVICE_BUSY'));
    backend.once('GET /auth/me', () => late.promise);
    renderAt('/login');

    await submitLogin();
    await heading('Aktif kampanyalar');
    await act(async () => {
      late.resolve(problem(401, 'AUTHENTICATION_REQUIRED'));
      await late.promise;
    });

    expect(queryClient.getQueryData(['auth', 'me'])).toMatchObject({ id: CUSTOMER.id });
    expect(backend.to('GET /auth/me').length).toBeLessThanOrEqual(2);
  });
});

describe('login page during the first session check', () => {
  it('shows its card without a form, and then the form in the same place', async () => {
    const answer = deferred<Response>();
    backend.once('GET /auth/me', () => answer.promise);
    renderAt('/login');

    const card = (await heading('Giriş yap')).parentElement ?? document.body;
    expect(within(card).getByRole('status')).toHaveTextContent('Oturum kontrol ediliyor…');
    expect(screen.queryByLabelText('E-posta')).not.toBeInTheDocument();
    answer.resolve(problem(401, 'AUTHENTICATION_REQUIRED'));

    const focused = await within(card).findByLabelText('E-posta');
    await waitFor(() => expect(focused).toHaveFocus());
    expect(within(card).queryByRole('status')).not.toBeInTheDocument();
  });
});

describe('login form during later session checks', () => {
  async function expectFormKept(startCheck: () => Promise<unknown>) {
    const answer = deferred<Response>();
    const email = await screen.findByLabelText('E-posta');
    await userEvent.type(email, 'kisi@example.test');
    const checksBefore = backend.to('GET /auth/me').length;
    backend.once('GET /auth/me', () => answer.promise);

    await startCheck();
    await waitFor(() => expect(backend.to('GET /auth/me').length).toBeGreaterThan(checksBefore));
    await nextTask();

    expect(screen.getByLabelText('E-posta')).toBe(email);
    expect(email).toHaveValue('kisi@example.test');
    answer.resolve(problem(401, 'AUTHENTICATION_REQUIRED'));
    expect(await screen.findByLabelText('E-posta')).toBe(email);
  }

  it('keeps the input when the failed check is repeated', async () => {
    backend.always('GET /auth/me', () => problem(503, 'SERVICE_BUSY'));
    renderAt('/login');
    const retry = await screen.findByRole('button', { name: 'Oturumu yenile' });

    await expectFormKept(() => userEvent.click(retry));
  });

  it('keeps the input when another tab restarts a check that is being retried', async () => {
    backend.once('GET /auth/me', () => problem(503, 'SERVICE_BUSY'));
    backend.once('GET /auth/me', () => new Promise(() => undefined));
    renderAt('/login');

    await expectFormKept(() => {
      otherTab.postMessage('changed');
      return Promise.resolve();
    });
  });

  it('shows the form at once when an earlier check failed', async () => {
    backend.always('GET /auth/me', () => problem(503, 'SERVICE_BUSY'));
    const { router } = renderAt('/');
    await screen.findByRole('button', { name: 'Oturumu yenile' });
    expect(screen.getByText('Oturum bilgisi alınamadı.')).toHaveAttribute('role', 'alert');
    backend.always('GET /auth/me', () => new Promise(() => undefined));

    await act(() => router.navigate('/login'));

    expect(await screen.findByLabelText('E-posta')).toBeInTheDocument();
  });
});

describe('login whose answer is lost', () => {
  const lost: [string, () => Response | Promise<Response>][] = [
    ['the connection breaks', () => Promise.reject(new TypeError('Failed to fetch'))],
    ['the answer is unreadable', () => new Response('<html>')],
    ['the answer is not a user', () => json({})],
  ];

  it.each(lost)('continues with the session that was opened when %s', async (_name, answer) => {
    backend.once('POST /auth/login', () => {
      backend.user = CUSTOMER;
      return answer();
    });
    const { address } = renderAt('/login?returnTo=/orders/1');

    await submitLogin();

    await waitFor(() => expect(address()).toBe('/orders/1'));
    expect(await screen.findByText('Mert Müşteri')).toBeInTheDocument();
    await waitFor(() => expect(heardByOtherTab).toEqual(['changed']));
  });

  it.each(lost)('shows the error if no session was opened when %s', async (_name, answer) => {
    backend.once('POST /auth/login', answer);
    renderAt('/login');

    await submitLogin();

    expect(await screen.findByText(/yeniden deneyin/)).toBeInTheDocument();
    await waitFor(() => expect(backend.to('GET /auth/me')).toHaveLength(2));
    await nextTask();
    expect(screen.getByText(/yeniden deneyin/)).toBeInTheDocument();
    expect(screen.getByLabelText('E-posta')).toHaveValue('kisi@example.test');
    expect(heardByOtherTab).toEqual([]);
  });
});

describe('other tabs', () => {
  it('hear about login and logout, without any user data', async () => {
    renderAt('/login');
    await submitLogin();
    await waitFor(() => expect(heardByOtherTab).toEqual(['changed']));

    await userEvent.click(await screen.findByRole('button', { name: 'Çıkış yap' }));
    await waitFor(() => expect(heardByOtherTab).toEqual(['changed', 'logout']));
  });

  it('hear about a session that ended', async () => {
    backend.user = CUSTOMER;
    renderAt('/');
    await screen.findByText('Mert Müşteri');
    backend.always('GET /orders/1', () => problem(401, 'AUTHENTICATION_REQUIRED'));

    await act(() => apiRequest('/orders/1').catch(() => undefined));

    await waitFor(() => expect(heardByOtherTab).toEqual(['changed']));
  });

  it('are followed without an echo and without waiting for the focus', async () => {
    backend.user = ADMIN;
    const { address } = renderAt('/admin/dashboard');
    await heading('Genel bakış');
    queryClient.setQueryData(['orders'], ['secret order']);

    backend.user = null;
    otherTab.postMessage('changed');

    expect(await heading('Giriş yap')).toBeInTheDocument();
    expect(address()).toBe('/login?returnTo=%2Fadmin%2Fdashboard');
    expect(queryClient.getQueryData(['orders'])).toBeUndefined();
    await nextTask();
    expect(heardByOtherTab).toEqual([]);
    expect(backend.to('GET /auth/me')).toHaveLength(2);
  });

  it('are ignored after the application was closed', async () => {
    const { unmount } = renderAt('/');
    await screen.findByRole('link', { name: 'Giriş yap' });
    unmount();

    otherTab.postMessage('changed');
    await nextTask();

    expect(backend.to('GET /auth/me')).toHaveLength(1);
  });

  it('are not needed: login works without BroadcastChannel', async () => {
    vi.stubGlobal('BroadcastChannel', undefined);
    renderAt('/login');

    await submitLogin();

    expect(await screen.findByText('Mert Müşteri')).toBeInTheDocument();
  });
});

describe('protected routes', () => {
  it('does not redirect an anonymous visitor on a public page', async () => {
    const { address } = renderAt('/');

    expect(await screen.findByRole('link', { name: 'Giriş yap' })).toHaveAttribute(
      'href',
      '/login',
    );
    expect(address()).toBe('/');
  });

  it('shows nothing of the admin area while the session is checked', async () => {
    const answer = deferred<Response>();
    backend.once('GET /auth/me', () => answer.promise);
    renderAt('/admin/dashboard');

    expect(await screen.findByRole('status')).toHaveTextContent('Oturum kontrol ediliyor');
    expect(screen.queryByText('Genel bakış')).not.toBeInTheDocument();
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument();

    answer.resolve(json(ADMIN));
    expect(await heading('Genel bakış')).toBeInTheDocument();
  });

  it.each([
    ['a customer', CUSTOMER],
    ['an unknown role', { ...ADMIN, role: 'SUPER_ADMIN' }],
    ['a role in another case', { ...ADMIN, role: 'admin' }],
    ['a missing role', { id: 'x', email: 'x@example.test', displayName: 'X' }],
  ])('denies the admin area to %s', async (_name, user) => {
    backend.user = user;
    const { address } = renderAt('/admin/dashboard');

    expect(await heading('Erişim izni yok')).toBeInTheDocument();
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument();
    expect(address()).toBe('/admin/dashboard');
  });

  it('does not take an unavailable server for the end of the session', async () => {
    backend.always('GET /auth/me', () => problem(503, 'SERVICE_BUSY'));
    const { address } = renderAt('/admin/dashboard');

    expect(await heading('Oturum bilgisi alınamadı')).toBeInTheDocument();
    expect(address()).toBe('/admin/dashboard');

    backend.always('GET /auth/me', () => json(ADMIN));
    await userEvent.click(screen.getByRole('button', { name: 'Yeniden dene' }));
    expect(await heading('Genel bakış')).toBeInTheDocument();
  });

  it('reports an invalid user answer as an error', async () => {
    backend.always('GET /auth/me', () => json({ role: 'ADMIN' }));
    renderAt('/admin/dashboard');

    expect(await heading('Oturum bilgisi alınamadı')).toBeInTheDocument();
  });

  it.each([
    [CUSTOMER, 'Sepet'],
    [ADMIN, 'Erişim izni yok'],
  ])('guards other roles in the same way: %o', async (user, title) => {
    backend.user = user;
    renderAt('/sepet', [
      {
        path: '/sepet',
        element: (
          <RequireRole role="CUSTOMER">
            <h1>Sepet</h1>
          </RequireRole>
        ),
      },
    ]);

    expect(await heading(title)).toBeInTheDocument();
  });
});

describe('end of the session', () => {
  it('leads from a protected page to the login page and clears the data', async () => {
    backend.user = ADMIN;
    const { address } = renderAt('/admin/dashboard?tab=2');
    await heading('Genel bakış');
    queryClient.setQueryData(['orders'], ['secret order']);

    backend.user = null;
    backend.always('GET /admin/x', () => problem(401, 'AUTHENTICATION_REQUIRED'));
    await act(() => apiRequest('/admin/x').catch(() => undefined));

    expect(await heading('Giriş yap')).toBeInTheDocument();
    expect(address()).toBe('/login?returnTo=%2Fadmin%2Fdashboard%3Ftab%3D2');
    expect(queryClient.getQueryData(['orders'])).toBeUndefined();
  });

  it('keeps a public page open but shows the visitor as anonymous', async () => {
    backend.user = CUSTOMER;
    const { address } = renderAt('/');
    await screen.findByText('Mert Müşteri');

    backend.always('GET /orders/1', () => problem(401, 'AUTHENTICATION_REQUIRED'));
    await act(() => apiRequest('/orders/1').catch(() => undefined));

    expect(await screen.findByRole('link', { name: 'Giriş yap' })).toBeInTheDocument();
    expect(address()).toBe('/');
  });

  it('is not triggered by a late 401 from before the login', async () => {
    const late = deferred<Response>();
    backend.once('GET /orders/1', () => late.promise);
    renderAt('/login');
    await screen.findByLabelText('E-posta');
    const oldRequest = apiRequest('/orders/1').catch(() => undefined);

    await submitLogin();
    await heading('Aktif kampanyalar');
    await act(async () => {
      late.resolve(problem(401, 'AUTHENTICATION_REQUIRED'));
      await oldRequest;
    });

    expect(queryClient.getQueryData(['auth', 'me'])).toMatchObject({ id: CUSTOMER.id });
    expect(backend.to('GET /auth/me').length).toBeLessThanOrEqual(2);
  });

  it('is not triggered by a late 401 from before another tab logged in', async () => {
    const late = deferred<Response>();
    backend.once('GET /orders/1', () => late.promise);
    renderAt('/');
    await screen.findByRole('link', { name: 'Giriş yap' });
    const oldRequest = apiRequest('/orders/1').catch(() => undefined);

    backend.user = CUSTOMER;
    otherTab.postMessage('changed');
    await screen.findByText('Mert Müşteri');
    await act(async () => {
      late.resolve(problem(401, 'AUTHENTICATION_REQUIRED'));
      await oldRequest;
    });

    expect(queryClient.getQueryData(['auth', 'me'])).toMatchObject({ id: CUSTOMER.id });
  });

  it('is not assumed on the first answer or when the user stays the same', async () => {
    backend.user = CUSTOMER;
    queryClient.setQueryData(['products'], ['kept']);
    const sessionBefore = getCurrentSession();
    renderAt('/');
    await screen.findByText('Mert Müşteri');

    otherTab.postMessage('changed');
    await waitFor(() => expect(backend.to('GET /auth/me')).toHaveLength(2));
    await nextTask();

    expect(getCurrentSession()).toBe(sessionBefore);
    expect(queryClient.getQueryData(['products'])).toEqual(['kept']);
  });

  it('empties a disabled query that is on the screen', async () => {
    backend.user = CUSTOMER;
    queryClient.setQueryData(['owner'], 'Mert');
    renderAt('/', [{ path: '/', element: <OwnerOnScreen enabled={false} /> }]);
    expect(await screen.findByText('Sahibi: Mert')).toBeInTheDocument();

    backend.always('GET /orders/1', () => problem(401, 'AUTHENTICATION_REQUIRED'));
    await act(() => apiRequest('/orders/1').catch(() => undefined));
    await nextTask();

    expect(screen.queryByText('Sahibi: Mert')).not.toBeInTheDocument();
  });

  it('clears the data when another tab changed the user', async () => {
    backend.user = CUSTOMER;
    renderAt('/');
    await screen.findByText('Mert Müşteri');
    queryClient.setQueryData(['orders'], ['secret order']);

    backend.user = { ...CUSTOMER, id: 'c2', displayName: 'Başka Müşteri' };
    act(() => {
      focusManager.setFocused(false);
      focusManager.setFocused(true);
    });

    expect(await screen.findByText('Başka Müşteri')).toBeInTheDocument();
    expect(queryClient.getQueryData(['orders'])).toBeUndefined();
    focusManager.setFocused(undefined);
  });
});

describe('logout', () => {
  const clickLogout = async () =>
    userEvent.click(await screen.findByRole('button', { name: 'Çıkış yap' }));

  it('leaves the admin area for a public page and clears user and data', async () => {
    backend.user = ADMIN;
    const { address } = renderAt('/admin/dashboard');
    await heading('Genel bakış');
    queryClient.setQueryData(['orders'], ['secret order']);
    const aborted = vi.fn();
    void queryClient
      .fetchQuery({
        queryKey: ['slow'],
        queryFn: ({ signal }) =>
          new Promise((_resolve, reject) => {
            signal.addEventListener('abort', () => {
              aborted();
              reject(new Error('aborted'));
            });
          }),
      })
      .catch(() => undefined);

    await clickLogout();

    expect(await heading('Aktif kampanyalar')).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Giriş yap' })).toBeInTheDocument();
    expect(address()).toBe('/');
    expect(screen.queryByText('Ada Admin')).not.toBeInTheDocument();
    expect(queryClient.getQueryData(['orders'])).toBeUndefined();
    expect(aborted).toHaveBeenCalled();
    expect(document.cookie).toContain('XSRF-TOKEN=token-2');
  });

  it('counts as done when the session had already ended', async () => {
    backend.user = CUSTOMER;
    renderAt('/');
    await screen.findByText('Mert Müşteri');
    backend.user = null;

    await clickLogout();

    expect(await screen.findByRole('link', { name: 'Giriş yap' })).toBeInTheDocument();
    expect(screen.queryByText(/Çıkış yapılamadı/)).not.toBeInTheDocument();
  });

  it.each<[string, () => Response | Promise<Response>]>([
    ['the server is busy', () => problem(503, 'SERVICE_BUSY')],
    ['the network fails', () => Promise.reject(new TypeError('Failed to fetch'))],
  ])('keeps the user logged in and says so when %s', async (_name, answer) => {
    backend.user = ADMIN;
    backend.once('POST /auth/logout', answer);
    const { address } = renderAt('/admin/dashboard');

    await clickLogout();

    expect(await screen.findByText(/Çıkış yapılamadı/)).toBeInTheDocument();
    expect(screen.getByText('Ada Admin')).toBeInTheDocument();
    expect(address()).toBe('/admin/dashboard');

    await clickLogout();
    expect(await heading('Aktif kampanyalar')).toBeInTheDocument();
  });

  it('empties data that is still on the screen', async () => {
    let owner = 'Ada';
    backend.user = ADMIN;
    renderAt('/', [
      {
        path: '/',
        element: <OwnerOnScreen load={() => Promise.resolve(owner)} />,
      },
    ]);
    expect(await screen.findByText('Sahibi: Ada')).toBeInTheDocument();

    owner = 'yok';
    backend.always('GET /orders/1', () => problem(401, 'AUTHENTICATION_REQUIRED'));
    await act(() => apiRequest('/orders/1').catch(() => undefined));

    expect(await screen.findByText('Sahibi: yok')).toBeInTheDocument();
    expect(screen.queryByText('Sahibi: Ada')).not.toBeInTheDocument();
  });
});

function OwnerOnScreen({
  load = () => Promise.resolve('unused'),
  enabled = true,
}: {
  load?: () => Promise<string>;
  enabled?: boolean;
}) {
  const { data } = useQuery({ queryKey: ['owner'], queryFn: load, enabled });
  return <p>Sahibi: {data}</p>;
}
