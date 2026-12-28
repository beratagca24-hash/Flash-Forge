import { useQuery } from '@tanstack/react-query';
import { type ComponentType, type ReactNode, useId } from 'react';
import { Link } from 'react-router';

import {
  CheckIcon,
  ChevronRightIcon,
  ClockIcon,
  CrossIcon,
  WarningIcon,
} from '../../../shared/components/icons';
import { PageHeading } from '../../../shared/components/PageHeading';
import { QueryView } from '../../../shared/components/QueryView';
import { Skeleton } from '../../../shared/components/Skeleton';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import {
  type FigureName,
  FIGURES,
  type OperationsSummary,
  summaryQuery,
} from '../api/dashboard';
import { EVENT_STATUSES, PAYMENT_STATUSES, type StatusLook } from '../api/statuses';
import { StatusBadge } from '../components/StatusBadge';

export function DashboardPage() {
  useDocumentTitle('Genel bakış');
  const query = useQuery(summaryQuery);

  return (
    <>
      <PageHeading intro="Her sayı, geldiği listeyi açar.">Genel bakış</PageHeading>
      <QueryView
        query={query}
        loadingLabel="Sayılar yükleniyor…"
        skeleton={<DashboardSkeleton />}
        errorTitle="Sayılar yüklenemedi"
        errorHeadingLevel={2}
      >
        {(summary) => <Overview summary={summary} />}
      </QueryView>
    </>
  );
}

function Overview({ summary }: { summary: OperationsSummary }) {
  const card = (name: FigureName, label: string) => (
    <CountCard to={FIGURES[name].list} label={label} count={FIGURES[name].count(summary)} />
  );
  const attention = (
    name: FigureName,
    label: string,
    note: string,
    Sign: ComponentType<{ className?: string }>,
    tone: 'warning' | 'danger',
  ) => {
    const count = FIGURES[name].count(summary);
    const hasProblems = count > 0;
    return (
      <CountCard
        to={FIGURES[name].list}
        label={label}
        count={count}
        tone={hasProblems ? tone : 'quiet'}
        note={
          hasProblems ? (
            <>
              <Sign className="size-4" /> {note}
            </>
          ) : (
            <>
              <CheckIcon className="size-4 text-success" /> Kayıt yok
            </>
          )
        }
      />
    );
  };
  return (
    <div className="flex flex-col gap-8">
      <Group title="İlgilenilmesi gerekenler">
        {attention(
          'overduePayments',
          'Gecikmiş ödeme',
          'Mutabakat süresi geçti',
          ClockIcon,
          'warning',
        )}
        {attention(
          'unknownPayments',
          'Sonucu belirsiz ödeme',
          'Mutabakat bekliyor',
          WarningIcon,
          'warning',
        )}
        {attention(
          'deadEvents',
          'İşlenemeyen olay',
          'Denemeler tükendi',
          CrossIcon,
          'danger',
        )}
      </Group>
      <Group title="Siparişler">
        {card('pendingOrders', 'Ödeme bekleyen sipariş')}
        {card('confirmedOrders', 'Onaylanan sipariş')}
        {card('failedOrders', 'Ödemesi başarısız sipariş')}
      </Group>
      <div className="grid grid-cols-1 gap-8 lg:grid-cols-2 lg:gap-5">
        <StatusPanel title="Ödemeler" statuses={PAYMENTS_BY_STATUS} summary={summary} />
        <StatusPanel title="Olaylar" statuses={EVENTS_BY_STATUS} summary={summary} />
      </div>
      <Group title="Rezervasyonlar ve katalog" hasFour>
        {card('activeReservations', 'Aktif rezervasyon')}
        {card('payingReservations', 'Ödeme bekleyen rezervasyon')}
        {card('activeCampaigns', 'Aktif kampanya')}
        {card('productsOnSale', 'Satıştaki ürün')}
      </Group>
    </div>
  );
}

type StatusCounts = readonly [look: StatusLook, name: FigureName][];

const PAYMENTS_BY_STATUS: StatusCounts = [
  [PAYMENT_STATUSES.PENDING, 'pendingPayments'],
  [PAYMENT_STATUSES.UNKNOWN, 'unknownPayments'],
  [PAYMENT_STATUSES.SUCCEEDED, 'succeededPayments'],
  [PAYMENT_STATUSES.FAILED, 'failedPayments'],
  [PAYMENT_STATUSES.VOIDED, 'voidedPayments'],
];
const EVENTS_BY_STATUS: StatusCounts = [
  [EVENT_STATUSES.PENDING, 'pendingEvents'],
  [EVENT_STATUSES.PROCESSING, 'processingEvents'],
  [EVENT_STATUSES.PROCESSED, 'processedEvents'],
  [EVENT_STATUSES.RETRY_SCHEDULED, 'retriedEvents'],
  [EVENT_STATUSES.DEAD_LETTER, 'deadEvents'],
];

interface StatusPanelProps {
  title: string;
  statuses: StatusCounts;
  summary: OperationsSummary;
}

/** How many records are in each status, in the order in which a record passes them. */
function StatusPanel({ title, statuses, summary }: StatusPanelProps) {
  const headingId = useId();
  return (
    <section aria-labelledby={headingId}>
      <h2 id={headingId} className="mb-3 text-heading font-semibold tracking-tight">
        {title}
      </h2>
      <ul className={`${CARD} divide-y divide-line overflow-hidden`}>
        {statuses.map(([look, name]) => {
          const count = FIGURES[name].count(summary);
          return (
            <li key={name}>
              <Link
                to={FIGURES[name].list}
                className="flex min-h-11 items-center gap-3 px-4 -outline-offset-2 hover:bg-canvas"
              >
                <StatusBadge look={look} />{' '}
                <span
                  className={`ml-auto font-semibold tabular-nums ${count === 0 ? 'text-content-muted' : ''}`}
                >
                  {formatCount(count)}
                </span>
                <ChevronRightIcon className="size-4 text-content-muted" />
              </Link>
            </li>
          );
        })}
      </ul>
    </section>
  );
}

function formatCount(count: number): string {
  return new Intl.NumberFormat('tr-TR').format(count);
}

interface GroupProps {
  title: string;
  children: ReactNode;
  /** Four cards. */
  hasFour?: boolean;
}

function Group({ title, children, hasFour = false }: GroupProps) {
  const headingId = useId();
  return (
    <section aria-labelledby={headingId}>
      <h2 id={headingId} className="mb-3 text-heading font-semibold tracking-tight">
        {title}
      </h2>
      <ul className={hasFour ? GRID_OF_FOUR : GRID}>{children}</ul>
    </section>
  );
}

const GRID = 'grid grid-cols-1 gap-3 lg:grid-cols-3 lg:gap-5';
const GRID_OF_FOUR = 'grid grid-cols-1 gap-3 lg:grid-cols-4 lg:gap-5';
const CARD = 'rounded-panel bg-surface shadow-card';
/** The number at the right end, from lg on below the name. */
const CARD_LAYOUT =
  'flex items-center gap-3 border p-4 lg:flex-col lg:items-start lg:gap-2 lg:p-5';

/** Records with a problem are marked; without one, the card steps back behind the others. */
const TONES = {
  normal: { card: 'border-transparent', note: '', count: '' },
  quiet: { card: 'border-transparent', note: '', count: 'text-content-muted' },
  warning: { card: 'border-warning', note: 'font-semibold text-warning', count: 'text-warning' },
  danger: { card: 'border-danger', note: 'font-semibold text-danger', count: 'text-danger' },
};

interface CountCardProps {
  to: string;
  label: string;
  count: number;
  note?: ReactNode;
  tone?: keyof typeof TONES;
}

function CountCard({ to, label, count, note, tone = 'normal' }: CountCardProps) {
  const look = TONES[tone];
  return (
    <li>
      <Link
        to={to}
        className={`${CARD} ${CARD_LAYOUT} ${look.card} h-full transition-shadow hover:shadow-floating motion-reduce:transition-none`}
      >
        <span className="flex min-w-0 flex-1 flex-col gap-1 lg:contents">
          <span className="flex items-start justify-between gap-2 text-content-muted lg:w-full">
            {label}
            <ChevronRightIcon className="size-4 max-lg:hidden" />
          </span>
          {note !== undefined && (
            <span className={`flex items-center gap-1.5 text-body-sm lg:order-last ${look.note}`}>
              {note}
            </span>
          )}
        </span>{' '}
        <span
          className={`text-count font-semibold tracking-tight tabular-nums lg:mt-auto ${look.count}`}
        >
          {formatCount(count)}
        </span>
        <ChevronRightIcon className="size-4 text-content-muted lg:hidden" />
      </Link>
    </li>
  );
}

function DashboardSkeleton() {
  const cards = (count: 3 | 4, hasNotes = false) => (
    <div>
      <Skeleton className="mb-3 h-5 w-48" />
      <div className={count === 4 ? GRID_OF_FOUR : GRID}>
        {Array.from({ length: count }, (_, card) => (
          <div key={card} className={`${CARD} ${CARD_LAYOUT} border-transparent`}>
            <div className="flex flex-1 flex-col gap-1 lg:contents">
              {/* The longest name of the four takes two lines. */}
              <Skeleton className={`h-4.75 w-2/5 lg:w-3/5 ${count === 4 ? 'lg:h-9.5' : ''}`} />
              {hasNotes && <Skeleton className="h-4 w-1/2 lg:order-last" />}
            </div>
            <Skeleton className="h-7.75 w-12" />
          </div>
        ))}
      </div>
    </div>
  );
  const panel = (
    <div>
      <Skeleton className="mb-3 h-5 w-24" />
      <div className={`${CARD} divide-y divide-line`}>
        {Array.from({ length: PAYMENTS_BY_STATUS.length }, (_, row) => (
          <div key={row}>
            <div className="flex h-11 items-center justify-between px-4">
              <Skeleton className="h-5 w-28" />
              <Skeleton className="h-4 w-8" />
            </div>
          </div>
        ))}
      </div>
    </div>
  );
  return (
    <div className="flex flex-col gap-8">
      {cards(3, true)}
      {cards(3)}
      <div className="grid grid-cols-1 gap-8 lg:grid-cols-2 lg:gap-5">
        {panel}
        {panel}
      </div>
      {cards(4)}
    </div>
  );
}
