import { useQuery } from '@tanstack/react-query';
import { type ComponentType } from 'react';
import { Link, useSearchParams } from 'react-router';

import type { Page } from '../../../shared/api/types';
import { ButtonLink } from '../../../shared/components/Button';
import { DateTime } from '../../../shared/components/DateTime';
import {
  AlertIcon,
  CheckIcon,
  ChevronRightIcon,
  RefreshIcon,
} from '../../../shared/components/icons';
import { MessagePanel } from '../../../shared/components/MessagePanel';
import { PageHeading } from '../../../shared/components/PageHeading';
import { Pagination } from '../../../shared/components/Pagination';
import { QueryView } from '../../../shared/components/QueryView';
import { Skeleton } from '../../../shared/components/Skeleton';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { useFocusOnChange } from '../../../shared/hooks/useFocusOnChange';
import { formatMoney } from '../../../shared/lib/money';
import { readPage } from '../../../shared/lib/pageAddress';
import { orderPath, ordersQuery, type OrderSummary } from '../api/checkout';

/**
 * Shorter than on the page of the order, so that a row keeps its lines. Whether a payment is being
 * verified is only shown there.
 */
const STATUSES: Record<
  OrderSummary['status'],
  { label: string; icon: ComponentType<{ className?: string }>; color: string }
> = {
  PENDING_PAYMENT: { label: 'Ödeme işleniyor', icon: RefreshIcon, color: '' },
  CONFIRMED: { label: 'Onaylandı', icon: CheckIcon, color: 'text-accent' },
  PAYMENT_FAILED: { label: 'Tamamlanamadı', icon: AlertIcon, color: 'text-content-muted' },
};

export function MyOrdersPage() {
  useDocumentTitle('Siparişlerim');
  const [params] = useSearchParams();
  const page = readPage(params);
  const query = useQuery(ordersQuery(page));

  return (
    <>
      <PageHeading>Siparişlerim</PageHeading>
      <QueryView
        query={query}
        loadingLabel="Siparişler yükleniyor…"
        skeleton={<OrdersSkeleton />}
        errorTitle="Siparişler yüklenemedi"
        errorHeadingLevel={2}
      >
        {(orders) => <Orders orders={orders} requestedPage={page} />}
      </QueryView>
    </>
  );
}

function Orders({ orders, requestedPage }: { orders: Page<OrderSummary>; requestedPage: number }) {
  const { items, page, totalElements, totalPages } = orders;
  const headingRef = useFocusOnChange<HTMLHeadingElement>(requestedPage);

  if (totalElements === 0) {
    return (
      <MessagePanel
        title="Henüz siparişiniz yok"
        headingLevel={2}
        actions={<ButtonLink to="/">Aktif kampanyalara göz at</ButtonLink>}
      >
        <p>Bir kampanya ürününü rezerve edip onayladığınızda siparişiniz burada görünür.</p>
      </MessagePanel>
    );
  }
  if (items.length === 0) {
    return (
      <MessagePanel
        title="Bu sayfada sipariş yok"
        headingLevel={2}
        actions={<ButtonLink to="/orders">İlk sayfaya git</ButtonLink>}
      >
        <p>Liste bu sayfadan önce bitiyor.</p>
      </MessagePanel>
    );
  }
  return (
    <>
      <h2
        ref={headingRef}
        tabIndex={-1}
        className="mb-3 text-heading font-semibold tracking-tight outline-none"
      >
        {totalElements} sipariş
      </h2>
      <ul className={LIST}>
        {items.map((order) => (
          <OrderRow key={order.orderId} order={order} />
        ))}
      </ul>
      <Pagination page={page} totalPages={totalPages} />
    </>
  );
}

const LIST = 'divide-y divide-line overflow-hidden rounded-panel bg-surface shadow-card';
/** On a phone two lines: number and total, then date and state. From md on one line. */
const ROW =
  'grid grid-cols-[1fr_auto] items-center gap-x-4 gap-y-1.5 px-4 py-4 md:min-h-18 md:grid-cols-[1.2fr_1.2fr_1.4fr_1fr_auto] md:px-6';

function OrderRow({ order }: { order: OrderSummary }) {
  const { orderId, orderNumber, status, totalAmount, currency, createdAt } = order;
  const { label, icon: Icon, color } = STATUSES[status];
  return (
    // Rounded like the panel, so that its corners do not cut the focus ring.
    <li className="first:*:rounded-t-panel last:*:rounded-b-panel">
      <Link to={orderPath(orderId)} className={`${ROW} -outline-offset-2 hover:bg-canvas`}>
        <span className="font-semibold">{orderNumber}</span>{' '}
        <span className="text-right font-semibold tabular-nums md:order-4">
          {formatMoney({ amount: totalAmount, currency })}
        </span>{' '}
        <span className="text-body text-content-muted md:order-2">
          <DateTime instant={createdAt} isShort />
        </span>{' '}
        <span className={`flex items-center justify-end gap-1.5 text-body md:order-3 md:justify-start ${color}`}>
          <Icon className="size-4" />
          {label}
        </span>
        <ChevronRightIcon className="size-4 text-content-muted max-md:hidden md:order-5" />
      </Link>
    </li>
  );
}

function OrdersSkeleton() {
  return (
    <>
      <Skeleton className="mb-3 h-7 w-28" />
      <div className={LIST}>
        {Array.from({ length: 5 }, (_, row) => (
          <div key={row} className={ROW}>
            <Skeleton className="h-5 w-32" />
            <Skeleton className="h-5 w-20 justify-self-end md:order-4" />
            <Skeleton className="h-4 w-28 md:order-2" />
            <Skeleton className="h-4 w-24 justify-self-end md:order-3 md:justify-self-start" />
            <div className="size-4 max-md:hidden md:order-5" />
          </div>
        ))}
      </div>
    </>
  );
}
