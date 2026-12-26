import { redirect, type RouteObject } from 'react-router';

import { DashboardPage } from '../features/admin/pages/DashboardPage';
import { HomePage } from '../features/storefront/pages/HomePage';
import { AdminLayout } from './layouts/AdminLayout';
import { StorefrontLayout } from './layouts/StorefrontLayout';
import { NotFoundPage } from './pages/NotFoundPage';
import { RouteErrorPage } from './pages/RouteErrorPage';

const ADMIN_HOME = '/admin/dashboard';

// Each area has two error boundaries: the inner one keeps the layout when a page fails, the outer
// one covers a failure of the layout itself.
export const routes: RouteObject[] = [
  {
    path: '/',
    element: <StorefrontLayout />,
    errorElement: (
      <main>
        <RouteErrorPage homeTo="/" />
      </main>
    ),
    children: [
      {
        errorElement: <RouteErrorPage homeTo="/" />,
        children: [
          { index: true, element: <HomePage /> },
          { path: '*', element: <NotFoundPage homeTo="/" /> },
        ],
      },
    ],
  },
  {
    path: '/admin',
    element: <AdminLayout />,
    // Nothing is shown while the index redirect below resolves on first load.
    hydrateFallbackElement: <></>,
    errorElement: (
      <main>
        <RouteErrorPage homeTo={ADMIN_HOME} />
      </main>
    ),
    children: [
      {
        errorElement: <RouteErrorPage homeTo={ADMIN_HOME} />,
        children: [
          { index: true, loader: () => redirect(ADMIN_HOME) },
          { path: 'dashboard', element: <DashboardPage /> },
          { path: '*', element: <NotFoundPage homeTo={ADMIN_HOME} /> },
        ],
      },
    ],
  },
];
