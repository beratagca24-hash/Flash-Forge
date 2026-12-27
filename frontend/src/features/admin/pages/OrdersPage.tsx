import { ButtonLink } from '../../../shared/components/Button';
import { DateTime } from '../../../shared/components/DateTime';
import { PageHeading } from '../../../shared/components/PageHeading';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { formatMoney } from '../../../shared/lib/money';
import { listAddress } from '../api/adminList';
import { type AdminOrder, ORDERS } from '../api/records';
import { ORDER_STATUSES } from '../api/statuses';
import { AdminList } from '../components/AdminList';
import type { Column } from '../components/DataTable';
import { Details } from '../components/Details';
import { FullId, ShortId } from '../components/RecordId';
import { StatusBadge } from '../components/StatusBadge';

const COLUMNS: Column<AdminOrder>[] = [
  {
    header: 'Sipariş',
    cell: ({ orderNumber }) => (
      <span className="font-semibold whitespace-nowrap">{orderNumber}</span>
    ),
  },
  {
    header: 'Durum',
    cell: ({ status }) => <StatusBadge look={ORDER_STATUSES[status]} />,
    isStatus: true,
  },
  {
    header: 'Müşteri',
    cell: ({ customerId }) => <ShortId id={customerId} />,
    isSecondary: true,
  },
  {
    header: 'Tutar',
    cell: ({ totalAmount, currency }) => formatMoney({ amount: totalAmount, currency }),
    isNumeric: true,
  },
  {
    header: 'Oluşturulma',
    cell: ({ createdAt }) => <DateTime instant={createdAt} isShort />,
    sortField: 'createdAt',
  },
  {
    header: 'Güncellenme',
    cell: ({ updatedAt }) => <DateTime instant={updatedAt} isShort />,
    sortField: 'updatedAt',
    isSecondary: true,
  },
];

export function OrdersPage() {
  useDocumentTitle('Siparişler');
  return (
    <>
      <PageHeading>Siparişler</PageHeading>
      <AdminList
        definition={ORDERS}
        noun="sipariş"
        title="Siparişler"
        empty={{
          title: 'Henüz sipariş yok',
          text: 'Bir rezervasyon siparişe dönüşünce burada listelenir.',
          action: (
            <ButtonLink to="/admin/reservations" variant="secondary">
              Rezervasyonlara git
            </ButtonLink>
          ),
        }}
        columns={COLUMNS}
        rowKey={({ orderId }) => orderId}
        rowName={({ orderNumber }) => orderNumber}
        details={(order) => <OrderDetails order={order} />}
      />
    </>
  );
}

function OrderDetails({ order }: { order: AdminOrder }) {
  const { orderId, customerId } = order;
  return (
    <Details
      items={[
        { label: 'Sipariş kimliği', value: <FullId id={orderId} />, isId: true },
        { label: 'Rezervasyon kimliği', value: <FullId id={order.reservationId} />, isId: true },
        { label: 'Müşteri kimliği', value: <FullId id={customerId} />, isId: true },
        { label: 'Güncellenme', value: <DateTime instant={order.updatedAt} /> },
      ]}
      links={[
        { to: listAddress('/admin/payments', { orderId }), label: 'Ödeme' },
        { to: listAddress('/admin/orders', { customerId }), label: 'Müşterinin siparişleri' },
        { to: listAddress('/admin/events', { aggregateId: orderId }), label: 'Olaylar' },
      ]}
    />
  );
}
