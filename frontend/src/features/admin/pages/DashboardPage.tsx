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
import { type Counts, countsQuery, LISTS } from '../api/dashboard';

export function DashboardPage() {
  useDocumentTitle('Genel bakış');
  const query = useQuery(countsQuery);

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
        {(counts) => <Overview counts={counts} />}
      </QueryView>
    </>
  );
}

function Overview({ counts }: { counts: Counts }) {
  const card = (name: keyof Counts, label: string) => (
    <CountCard to={LISTS[name]} label={label} count={counts[name]} />
  );
  const attention = (
    name: keyof Counts,
    label: string,
    note: string,
    Sign: ComponentType<{ className?: string }>,
    tone: 'warning' | 'danger',
  ) => {
    const hasProblems = counts[name] > 0;
    return (
      <CountCard
        to={LISTS[name]}
        label={label}
        count={counts[name]}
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
      <Group title="Rezervasyonlar ve olaylar">
        {card('activeReservations', 'Aktif rezervasyon')}
        {card('payingReservations', 'Ödeme bekleyen rezervasyon')}
        {card('retriedEvents', 'Yeniden denenecek olay')}
      </Group>
      <Group title="Katalog">
        {card('activeCampaigns', 'Aktif kampanya')}
        {card('productsOnSale', 'Satıştaki ürün')}
      </Group>
    </div>
  );
}

function Group({ title, children }: { title: string; children: ReactNode }) {
  const headingId = useId();
  return (
    <section aria-labelledby={headingId}>
      <h2 id={headingId} className="mb-3 text-heading font-semibold tracking-tight">
        {title}
      </h2>
      <ul className={GRID}>{children}</ul>
    </section>
  );
}

const GRID = 'grid grid-cols-1 gap-3 lg:grid-cols-3 lg:gap-5';
const CARD = 'rounded-panel bg-surface shadow-card';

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
        className={`${CARD} ${look.card} flex h-full min-h-11 items-center gap-3 border p-4 transition-shadow hover:shadow-floating motion-reduce:transition-none lg:flex-col lg:items-start lg:gap-2 lg:p-5`}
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
          {new Intl.NumberFormat('tr-TR').format(count)}
        </span>
        <ChevronRightIcon className="size-4 text-content-muted lg:hidden" />
      </Link>
    </li>
  );
}

function DashboardSkeleton() {
  return (
    <div className="flex flex-col gap-8">
      {[3, 3, 3, 2].map((cards, group) => (
        <div key={group}>
          <Skeleton className="mb-3 h-5 w-48" />
          <div className={GRID}>
            {Array.from({ length: cards }, (_, card) => (
              <div key={card} className={`${CARD} flex justify-between p-4 lg:block lg:p-5`}>
                <Skeleton className="h-4 w-2/5 lg:w-3/5" />
                <Skeleton className="h-8 w-12 lg:mt-4" />
              </div>
            ))}
          </div>
        </div>
      ))}
    </div>
  );
}
