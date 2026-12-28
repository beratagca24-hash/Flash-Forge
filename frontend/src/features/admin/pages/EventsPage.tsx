import { useState } from 'react';

import { Button, ButtonLink, TextLink } from '../../../shared/components/Button';
import { DateTime } from '../../../shared/components/DateTime';
import { PageHeading } from '../../../shared/components/PageHeading';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { isUuid } from '../../../shared/lib/uuid';
import { listAddress } from '../api/adminList';
import { type AdminEvent, EVENTS } from '../api/records';
import { AGGREGATE_TYPES, EVENT_STATUSES, EVENT_TYPES, labelOf } from '../api/statuses';
import { AdminList } from '../components/AdminList';
import type { Column } from '../components/DataTable';
import { Details, StateNote } from '../components/Details';
import { FilterTabs, type FilterView } from '../components/FilterTabs';
import { SuccessNotice } from '../components/forms';
import { FullId, ShortId } from '../components/RecordId';
import { RefreshButton } from '../components/RefreshButton';
import { ReplayDialog } from '../components/ReplayDialog';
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

const VIEWS: FilterView[] = [
  { label: 'Tümü', filters: {} },
  { label: 'Yeniden denenecek', filters: { status: 'RETRY_SCHEDULED' } },
  { label: 'İşlenemeyen', filters: { status: 'DEAD_LETTER' } },
];

export function EventsPage() {
  useDocumentTitle('Olaylar');
  const [selected, setSelected] = useState<AdminEvent | null>(null);
  const [replayed, setReplayed] = useState<AdminEvent | null>(null);

  /** The last result goes: after a failure, it would read as the result of this event. */
  function handleReplay(event: AdminEvent) {
    setReplayed(null);
    setSelected(event);
  }

  function handleDone(event: AdminEvent) {
    setSelected(null);
    setReplayed(event);
  }

  return (
    <>
      <PageHeading>Olaylar</PageHeading>
      {replayed !== null && <ReplayedNotice event={replayed} />}
      <FilterTabs label="Olay görünümleri" definition={EVENTS} path="/admin/events" views={VIEWS} />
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
        details={(event) => <EventDetails event={event} onReplay={() => handleReplay(event)} />}
      />
      {selected !== null && (
        <ReplayDialog
          event={selected}
          onClose={() => setSelected(null)}
          onDone={() => handleDone(selected)}
        />
      )}
    </>
  );
}

/** The event is processed a moment later, so its result has to be looked up. */
function ReplayedNotice({ event: { eventId, eventType, aggregateId } }: { event: AdminEvent }) {
  return (
    <SuccessNotice>
      <p>
        <span className="font-semibold">“{labelOf(EVENT_TYPES, eventType)}” kuyruğa alındı.</span>{' '}
        <ShortId id={eventId} />{' '}
        Durumu “Bekliyor” oldu; sistem birkaç saniye içinde işler.
      </p>
      <div className="mt-2 flex flex-wrap items-center gap-x-5 gap-y-1">
        <RefreshButton definition={EVENTS} />
        <TextLink to={listAddress('/admin/events', { aggregateId })}>
          Kaydın olaylarını göster
        </TextLink>
      </div>
    </SuccessNotice>
  );
}

interface EventDetailsProps {
  event: AdminEvent;
  onReplay: () => void;
}

/** What a failure means for the operator; the other states need no explanation. */
function FailureNote({ event, onReplay }: EventDetailsProps) {
  const due = nextAttemptAt(event);
  if (event.status === 'RETRY_SCHEDULED') {
    return (
      <StateNote>
        Son deneme hata verdi. Sistem olayı kendiliğinden yeniden dener
        {due !== null && (
          <>
            {' '}
            (en erken <DateTime instant={due} />)
          </>
        )}
        ; bir şey yapmanız gerekmez.
      </StateNote>
    );
  }
  return event.status === 'DEAD_LETTER' ? (
    <StateNote
      action={
        <Button variant="secondary" size="sm" className="max-md:min-h-11" onClick={onReplay}>
          Yeniden işle
        </Button>
      }
    >
      Sistem olayı işleyemedi ve artık denemez. Önce son hatanın nedenini giderin, sonra olayı
      yeniden işletin.
    </StateNote>
  ) : null;
}

function EventDetails({ event, onReplay }: EventDetailsProps) {
  const { aggregateType, aggregateId, processedAt, lastError } = event;
  const due = nextAttemptAt(event);
  return (
    <Details
      note={<FailureNote event={event} onReplay={onReplay} />}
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

/** The API finds no reservation and no payment by its own ID, but the records that belong to it. */
function relatedList({ aggregateType, aggregateId, payload }: AdminEvent) {
  switch (aggregateType) {
    case 'ORDER':
      return [
        {
          to: listAddress('/admin/payments', { orderId: aggregateId }),
          label: 'Siparişin ödemesi',
        },
      ];
    case 'PAYMENT': {
      const orderId = orderIdOf(payload);
      return orderId === undefined
        ? []
        : [{ to: listAddress('/admin/payments', { orderId }), label: 'Ödeme' }];
    }
    case 'RESERVATION':
      return [
        {
          to: listAddress('/admin/orders', { reservationId: aggregateId }),
          label: 'Rezervasyonun siparişi',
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

/** Every payment event names its order (Architecture.md §6.9). */
function orderIdOf(payload: unknown): string | undefined {
  const { orderId } = (payload ?? {}) as { orderId?: unknown };
  return typeof orderId === 'string' && isUuid(orderId) ? orderId : undefined;
}
