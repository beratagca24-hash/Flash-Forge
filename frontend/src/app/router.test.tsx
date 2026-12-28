import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ADMIN, type FakeBackend, installFakeBackend } from '../../tests/fakeBackend';
import { createQueryClient } from '../shared/api/queryClient';
import { AppProviders } from './providers';
import { routes } from './router';

let backend: FakeBackend;

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(<AppProviders queryClient={createQueryClient()} router={router} />);
  return router;
}

async function findPageHeading(name: string) {
  const heading = await screen.findByRole('heading', { level: 1, name });
  expect(screen.getByRole('main')).toContainElement(heading);
  return heading;
}

function expectStorefrontLayout() {
  expect(screen.getByRole('main').closest('[data-area]')).toHaveAttribute(
    'data-area',
    'storefront',
  );
  expect(
    within(screen.getByRole('banner')).getByRole('link', { name: 'FlashForge' }),
  ).toBeInTheDocument();
  expect(screen.getByRole('contentinfo')).toBeInTheDocument();
  expect(screen.queryByRole('navigation', { name: 'Yönetim menüsü' })).not.toBeInTheDocument();
}

function expectAdminLayout() {
  expect(screen.getByRole('main').closest('[data-area]')).toHaveAttribute('data-area', 'admin');
  expect(
    within(screen.getByRole('banner')).getByRole('link', { name: 'FlashForge Yönetim' }),
  ).toBeInTheDocument();
  expect(screen.getByRole('navigation', { name: 'Yönetim menüsü' })).toBeInTheDocument();
  expect(screen.queryByRole('contentinfo')).not.toBeInTheDocument();
}

beforeEach(() => {
  backend = installFakeBackend();
  // jsdom has no scrolling; ScrollRestoration calls this on navigation.
  vi.spyOn(window, 'scrollTo').mockImplementation(() => undefined);
});

afterEach(() => backend.uninstall());

describe('storefront', () => {
  it('shows the home page in the storefront layout', async () => {
    renderAt('/');

    expect(await findPageHeading('Aktif kampanyalar')).toBeInTheDocument();
    expectStorefrontLayout();
    expect(document.title).toBe('Aktif kampanyalar | FlashForge');
  });

  it.each(['/olmayan-sayfa', '/a/b/c', '/administrator'])(
    'shows the 404 page in the storefront layout for %s',
    async (path) => {
      renderAt(path);

      expect(await findPageHeading('Sayfa bulunamadı')).toBeInTheDocument();
      expectStorefrontLayout();
    },
  );

  it('leads from the 404 page to the home page and moves the focus to the content', async () => {
    renderAt('/olmayan-sayfa');

    await userEvent.click(await screen.findByRole('link', { name: 'Ana sayfaya dön' }));

    expect(await findPageHeading('Aktif kampanyalar')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('main')).toHaveFocus());
  });
});

describe('admin', () => {
  beforeEach(() => {
    backend.user = ADMIN;
  });

  it('shows the dashboard in the admin layout and marks it as the current page', async () => {
    renderAt('/admin/dashboard');

    expect(await findPageHeading('Genel bakış')).toBeInTheDocument();
    expectAdminLayout();
    expect(screen.getByRole('link', { name: 'Genel bakış' })).toHaveAttribute(
      'aria-current',
      'page',
    );
  });

  it('redirects /admin to the dashboard', async () => {
    const router = renderAt('/admin');

    expect(await findPageHeading('Genel bakış')).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/admin/dashboard');
  });

  it('shows the 404 page in the admin layout and leads back to the dashboard', async () => {
    const router = renderAt('/admin/olmayan/sayfa');

    expect(await findPageHeading('Sayfa bulunamadı')).toBeInTheDocument();
    expectAdminLayout();

    await userEvent.click(screen.getByRole('link', { name: 'Genel bakışa dön' }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/admin/dashboard'));
  });
});

it.each(['/', '/admin/dashboard'])('offers a skip link first at %s', async (path) => {
  backend.user = ADMIN;
  renderAt(path);
  await screen.findByRole('banner');
  const main = screen.getByRole('main');

  await userEvent.tab();

  const skipLink = screen.getByRole('link', { name: 'İçeriğe geç' });
  expect(skipLink).toHaveFocus();
  expect(skipLink).toHaveAttribute('href', `#${main.id}`);
});
