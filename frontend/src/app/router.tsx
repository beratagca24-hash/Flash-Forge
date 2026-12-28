import { redirect, type RouteObject } from 'react-router';

import { CampaignListPage } from '../features/admin/pages/CampaignListPage';
import { DashboardPage } from '../features/admin/pages/DashboardPage';
import { EditProductPage } from '../features/admin/pages/EditProductPage';
import { EventsPage } from '../features/admin/pages/EventsPage';
import { InventoryPage } from '../features/admin/pages/InventoryPage';
import { ManageCampaignPage } from '../features/admin/pages/ManageCampaignPage';
import { NewCampaignPage } from '../features/admin/pages/NewCampaignPage';
import { NewProductPage } from '../features/admin/pages/NewProductPage';
import { OrdersPage } from '../features/admin/pages/OrdersPage';
import { PaymentsPage } from '../features/admin/pages/PaymentsPage';
import { AllProductsPage, ProductsOnSalePage } from '../features/admin/pages/ProductListPages';
import { ReservationsPage } from '../features/admin/pages/ReservationsPage';
import { RequireLogin } from '../features/auth/components/RequireLogin';
import { RequireRole } from '../features/auth/components/RequireRole';
import { LoginPage } from '../features/auth/pages/LoginPage';
import { ADMIN_HOME } from '../features/auth/returnAddress';
import { MyOrdersPage } from '../features/checkout/pages/MyOrdersPage';
import { OrderPage } from '../features/checkout/pages/OrderPage';
import { ReservationPage } from '../features/checkout/pages/ReservationPage';
import { CampaignPage } from '../features/storefront/pages/CampaignPage';
import { HomePage } from '../features/storefront/pages/HomePage';
import { ProductPage } from '../features/storefront/pages/ProductPage';
import { ProductsPage } from '../features/storefront/pages/ProductsPage';
import { AdminAccessDenied, AdminLayout } from './layouts/AdminLayout';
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
          {
            element: <RequireLogin />,
            children: [
              { path: 'reservations/:reservationId', element: <ReservationPage /> },
              { path: 'orders', element: <MyOrdersPage /> },
              { path: 'orders/:orderId', element: <OrderPage /> },
            ],
          },
          { path: 'login', element: <LoginPage /> },
          { path: '*', element: <NotFoundPage homeTo="/" /> },
        ],
      },
    ],
  },
  {
    path: '/admin',
    element: (
      <RequireRole role="ADMIN" deniedPage={<AdminAccessDenied />}>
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
          { path: 'products', element: <ProductsOnSalePage /> },
          { path: 'products/all', element: <AllProductsPage /> },
          { path: 'products/new', element: <NewProductPage /> },
          { path: 'products/:productId', element: <EditProductPage /> },
          { path: 'campaigns', element: <CampaignListPage /> },
          { path: 'campaigns/new', element: <NewCampaignPage /> },
          { path: 'campaigns/:campaignId', element: <ManageCampaignPage /> },
          { path: 'inventory', element: <InventoryPage /> },
          { path: 'reservations', element: <ReservationsPage /> },
          { path: 'orders', element: <OrdersPage /> },
          { path: 'payments', element: <PaymentsPage /> },
          { path: 'events', element: <EventsPage /> },
          { path: '*', element: <NotFoundPage homeTo={ADMIN_HOME} /> },
        ],
      },
    ],
  },
];
