import { ButtonLink } from '../../../shared/components/Button';
import { DateTime } from '../../../shared/components/DateTime';
import { PageHeading } from '../../../shared/components/PageHeading';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { listAddress } from '../api/adminList';
import { type AdminEvent, EVENTS } from '../api/records';
import { AGGREGATE_TYPES, EVENT_STATUSES, EVENT_TYPES, labelOf } from '../api/statuses';
import { AdminList } from '../components/AdminList';
import type { Column } from '../components/DataTable';
import { Details } from '../components/Details';
import { FullId } from '../components/RecordId';
import { StatusBadge } from '../components/StatusBadge';

/** The API keeps the time of the last attempt after it was made; only these two wait for one. */
function nextAttemptAt({ status, nextAttemptAt: at }: AdminEvent): string | null {
  return status === 'PENDING' || status === 'RETRY_SCHEDULED' ? at : null;
}

const COLUMNS: Column<AdminEvent>[] = [
  {
    header: 'Olay',
    cell: ({ eventType }) => (
      <>
        <span className="font-semibold">{labelOf(EVENT_TYPES, eventType)}</span>
        <span className="mt-0.5 block text-body-sm text-content-muted">{eventType}</span>
      </>
    ),
  },
  {
    header: 'Durum',
    cell: ({ status }) => <StatusBadge look={EVENT_STATUSES[status]} />,
    isStatus: true,
  },
  {
    header: 'Deneme',
    cell: ({ attemptCount }) => attemptCount,
    isNumeric: true,
    isSecondary: true,
  },
  {
    header: 'Oluşturulma',
    cell: ({ createdAt }) => <DateTime instant={createdAt} isShort />,
    sortField: 'createdAt',
  },
  {
    header: 'Sonraki deneme',
    cell: (event) => {
      const due = nextAttemptAt(event);
      return due === null ? '–' : <DateTime instant={due} isShort />;
    },
    sortField: 'nextAttemptAt',
    isSecondary: true,
  },
  {
    header: 'Güncellenme',
    cell: ({ updatedAt }) => <DateTime instant={updatedAt} isShort />,
    sortField: 'updatedAt',
    isSecondary: true,
  },
];

export function EventsPage() {
  useDocumentTitle('Olaylar');
  return (
    <>
      <PageHeading>Olaylar</PageHeading>
      <AdminList
        definition={EVENTS}
        noun="olay"
        title="Olaylar"
        empty={{
          title: 'Henüz olay yok',
          text: 'Rezervasyon, sipariş, ödeme ve stok değişiklikleri burada listelenir.',
          action: (
            <ButtonLink to="/admin/inventory" variant="secondary">
              Stoğa git
            </ButtonLink>
          ),
        }}
        columns={COLUMNS}
        secondLine="text"
        rowKey={({ eventId }) => eventId}
        rowName={({ eventType, eventId }) => `${labelOf(EVENT_TYPES, eventType)}, ${eventId}`}
        details={(event) => <EventDetails event={event} />}
      />
    </>
  );
}

function EventDetails({ event }: { event: AdminEvent }) {
  const { aggregateType, aggregateId, processedAt, lastError } = event;
  const due = nextAttemptAt(event);
  return (
    <Details
      items={[
        { label: 'Olay kimliği', value: <FullId id={event.eventId} />, isId: true },
        {
          label: `${labelOf(AGGREGATE_TYPES, aggregateType)} kaydının kimliği`,
          value: <FullId id={aggregateId} />,
          isId: true,
        },
        {
          label: 'Destek kodu',
          value: event.correlationId === null ? null : <FullId id={event.correlationId} />,
          isId: true,
        },
        { label: 'Deneme', value: event.attemptCount },
        {
          label: 'Sonraki deneme',
          value: due === null ? null : <DateTime instant={due} />,
        },
        {
          label: 'İşlenme',
          value: processedAt === null ? null : <DateTime instant={processedAt} />,
        },
        { label: 'Güncellenme', value: <DateTime instant={event.updatedAt} /> },
        {
          label: 'Son hata',
          value: lastError === null ? null : <span className="font-mono">{lastError}</span>,
          isWide: true,
        },
        {
          label: `İçerik (şema sürümü ${event.schemaVersion})`,
          value: (
            <pre className="mt-1 rounded-control border border-line bg-canvas p-3 font-mono text-body-sm leading-normal whitespace-pre-wrap wrap-anywhere">
              {JSON.stringify(event.payload, null, 2)}
            </pre>
          ),
          isWide: true,
        },
      ]}
      links={[
        ...relatedList(event),
        { to: listAddress('/admin/events', { aggregateId }), label: 'Bu kaydın bütün olayları' },
      ]}
    />
  );
}

/** Reservations and payments cannot be looked up by their own ID, so they have no link. */
function relatedList({ aggregateType, aggregateId }: AdminEvent) {
  switch (aggregateType) {
    case 'ORDER':
      return [
        {
          to: listAddress('/admin/payments', { orderId: aggregateId }),
          label: 'Siparişin ödemesi',
        },
      ];
    case 'INVENTORY':
      return [
        { to: listAddress('/admin/inventory', { productId: aggregateId }), label: 'Ürünün stoğu' },
      ];
    default:
      return [];
  }
}
