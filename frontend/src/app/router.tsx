import { redirect, type RouteObject } from 'react-router';

import { DashboardPage } from '../features/admin/pages/DashboardPage';
import { RequireRole } from '../features/auth/components/RequireRole';
import { LoginPage } from '../features/auth/pages/LoginPage';
import { ADMIN_HOME } from '../features/auth/returnAddress';
import { CampaignPage } from '../features/storefront/pages/CampaignPage';
import { HomePage } from '../features/storefront/pages/HomePage';
import { ProductPage } from '../features/storefront/pages/ProductPage';
import { ProductsPage } from '../features/storefront/pages/ProductsPage';
import { AdminLayout } from './layouts/AdminLayout';
import { StorefrontLayout } from './layouts/StorefrontLayout';
import { NotFoundPage } from './pages/NotFoundPage';
import { RouteErrorPage } from './pages/RouteErrorPage';

// Each area has two error boundaries: the inner one keeps the layout when a page fails, the outer
// one covers a failure of the layout itself.
export const routes: RouteObject[] = [
  {
    path: '/',
    element: <StorefrontLayout />,
    errorElement: (
      <main data-area="storefront" className="p-4 md:p-8">
        <RouteErrorPage homeTo="/" />
      </main>
    ),
    children: [
      {
        errorElement: <RouteErrorPage homeTo="/" />,
        children: [
          { index: true, element: <HomePage /> },
          { path: 'campaigns/:campaignId', element: <CampaignPage /> },
          { path: 'products', element: <ProductsPage /> },
          { path: 'products/:productId', element: <ProductPage /> },
          { path: 'login', element: <LoginPage /> },
          { path: '*', element: <NotFoundPage homeTo="/" /> },
        ],
      },
    ],
  },
  {
    path: '/admin',
    element: (
      <RequireRole role="ADMIN">
        <AdminLayout />
      </RequireRole>
    ),
    // Nothing is shown while the index redirect below resolves on first load.
    hydrateFallbackElement: <></>,
    errorElement: (
      <main data-area="admin" className="p-4 md:p-6">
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
