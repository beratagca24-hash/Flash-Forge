import { render, screen, within } from '@testing-library/react';
import { createMemoryRouter } from 'react-router';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

import { ADMIN, type FakeBackend, installFakeBackend } from '../../tests/fakeBackend';
import { createQueryClient } from '../shared/api/queryClient';
import { AppProviders } from './providers';
import { routes } from './router';

const failure = vi.hoisted(() => ({ layout: false }));

vi.mock('../features/storefront/pages/HomePage', () => ({
  HomePage: () => {
    throw new Error('secret storefront detail');
  },
}));
vi.mock('../features/admin/pages/DashboardPage', () => ({
  DashboardPage: () => {
    throw new Error('secret admin detail');
  },
}));
vi.mock(import('./layouts/StorefrontLayout'), async (importOriginal) => {
  const { StorefrontLayout } = await importOriginal();
  return {
    StorefrontLayout: () => {
      if (failure.layout) {
        throw new Error('secret layout detail');
      }
      return <StorefrontLayout />;
    },
  };
});

let backend: FakeBackend;

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(<AppProviders queryClient={createQueryClient()} router={router} />);
}

beforeEach(() => {
  backend = installFakeBackend();
  backend.user = ADMIN;
  vi.spyOn(window, 'scrollTo').mockImplementation(() => undefined);
  // React and React Router report the caught error on the console.
  vi.spyOn(console, 'error').mockImplementation(() => undefined);
});

afterEach(() => {
  failure.layout = false;
  backend.uninstall();
  vi.restoreAllMocks();
});

async function expectGenericError() {
  await screen.findByRole('heading', { name: 'Bir sorun oluştu' });
  expect(within(screen.getByRole('main')).getByRole('alert')).toBeInTheDocument();
  expect(document.body).not.toHaveTextContent(/secret|Error|\.tsx/);
}

it('shows a generic message inside the storefront layout when a page fails', async () => {
  renderAt('/');

  await expectGenericError();
  expect(screen.getByRole('contentinfo')).toBeInTheDocument();
  expect(screen.getByRole('link', { name: 'Ana sayfaya dön' })).toHaveAttribute('href', '/');
});

it('shows a generic message inside the admin layout when a page fails', async () => {
  renderAt('/admin/dashboard');

  await expectGenericError();
  expect(screen.getByRole('navigation', { name: 'Yönetim menüsü' })).toBeInTheDocument();
  expect(screen.getByRole('link', { name: 'Genel bakışa dön' })).toHaveAttribute(
    'href',
    '/admin/dashboard',
  );
});

it('still shows the generic message when the layout itself fails', async () => {
  failure.layout = true;
  renderAt('/');

  await expectGenericError();
  expect(screen.queryByRole('banner')).not.toBeInTheDocument();
  expect(screen.getByRole('main')).toHaveAttribute('data-area', 'storefront');
});
