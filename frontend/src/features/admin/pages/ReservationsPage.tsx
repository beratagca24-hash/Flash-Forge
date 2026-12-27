import { ButtonLink } from '../../../shared/components/Button';
import { DateTime } from '../../../shared/components/DateTime';
import { PageHeading } from '../../../shared/components/PageHeading';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { formatMoney } from '../../../shared/lib/money';
import { listAddress } from '../api/adminList';
import { type AdminReservation, RESERVATIONS } from '../api/records';
import { RESERVATION_STATUSES } from '../api/statuses';
import { AdminList } from '../components/AdminList';
import type { Column } from '../components/DataTable';
import { Details } from '../components/Details';
import { FullId, ShortId } from '../components/RecordId';
import { StatusBadge } from '../components/StatusBadge';

const COLUMNS: Column<AdminReservation>[] = [
  { header: 'Rezervasyon', cell: ({ reservationId }) => <ShortId id={reservationId} /> },
  {
    header: 'Durum',
    cell: ({ status }) => <StatusBadge look={RESERVATION_STATUSES[status]} />,
    isStatus: true,
  },
  {
    header: 'Ürün',
    cell: ({ productId }) => <ShortId id={productId} />,
    isSecondary: true,
  },
  {
    header: 'Adet × fiyat',
    cell: ({ quantity, unitPrice, currency }) => (
      <span className="whitespace-nowrap">
        {quantity} × {formatMoney({ amount: unitPrice, currency })}
      </span>
    ),
    isNumeric: true,
  },
  {
    header: 'Oluşturulma',
    cell: ({ createdAt }) => <DateTime instant={createdAt} isShort />,
    sortField: 'createdAt',
  },
  {
    header: 'Geçerlilik sonu',
    cell: ({ expiresAt }) => <DateTime instant={expiresAt} isShort />,
    sortField: 'expiresAt',
    isSecondary: true,
  },
  {
    header: 'Güncellenme',
    cell: ({ updatedAt }) => <DateTime instant={updatedAt} isShort />,
    sortField: 'updatedAt',
    isSecondary: true,
  },
];

export function ReservationsPage() {
  useDocumentTitle('Rezervasyonlar');
  return (
    <>
      <PageHeading>Rezervasyonlar</PageHeading>
      <AdminList
        definition={RESERVATIONS}
        noun="rezervasyon"
        title="Rezervasyonlar"
        empty={{
          title: 'Henüz rezervasyon yok',
          text: 'Müşteriler bir kampanyadan ürün ayırınca burada listelenir.',
          action: (
            <ButtonLink to="/admin/campaigns" variant="secondary">
              Kampanyalara git
            </ButtonLink>
          ),
        }}
        columns={COLUMNS}
        rowKey={({ reservationId }) => reservationId}
        rowName={({ reservationId }) => reservationId}
        details={(reservation) => <ReservationDetails reservation={reservation} />}
      />
    </>
  );
}

function ReservationDetails({ reservation }: { reservation: AdminReservation }) {
  const { reservationId, productId, campaignId, customerId } = reservation;
  return (
    <Details
      items={[
        { label: 'Rezervasyon kimliği', value: <FullId id={reservationId} />, isId: true },
        { label: 'Ürün kimliği', value: <FullId id={productId} />, isId: true },
        { label: 'Kampanya kimliği', value: <FullId id={campaignId} />, isId: true },
        { label: 'Müşteri kimliği', value: <FullId id={customerId} />, isId: true },
        { label: 'Geçerlilik sonu', value: <DateTime instant={reservation.expiresAt} /> },
        { label: 'Güncellenme', value: <DateTime instant={reservation.updatedAt} /> },
      ]}
      links={[
        { to: listAddress('/admin/orders', { reservationId }), label: 'Sipariş' },
        { to: listAddress('/admin/inventory', { productId }), label: 'Ürünün stoğu' },
        { to: `/admin/campaigns/${campaignId}`, label: 'Kampanya' },
        {
          to: listAddress('/admin/reservations', { customerId }),
          label: 'Müşterinin rezervasyonları',
        },
        { to: listAddress('/admin/events', { aggregateId: reservationId }), label: 'Olaylar' },
      ]}
    />
  );
}
