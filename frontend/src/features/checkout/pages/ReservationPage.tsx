import { useQuery, useQueryClient } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { Navigate, useNavigate, useParams } from 'react-router';

import { hasErrorCode } from '../../../shared/api/errors';
import { Breadcrumb } from '../../../shared/components/Breadcrumb';
import { Button, ButtonLink, TextLink } from '../../../shared/components/Button';
import { CountdownPanel } from '../../../shared/components/Countdown';
import { AlertIcon, CheckIcon, ClockIcon, ReceiptIcon } from '../../../shared/components/icons';
import { QueryView } from '../../../shared/components/QueryView';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { useIdempotentRequest } from '../../../shared/hooks/useIdempotentRequest';
import { useMediaQuery } from '../../../shared/hooks/useMediaQuery';
import { useRemainingTime } from '../../../shared/hooks/useRemainingTime';
import { totalAmount } from '../../../shared/lib/money';
import { isUuid } from '../../../shared/lib/uuid';
import { CAMPAIGNS, InvalidLink } from '../../storefront/components/missingPages';
import { type Order, orderPath, type Reservation, reservationQuery } from '../api/checkout';
import { ReservationSkeleton } from '../components/CheckoutSkeleton';
import { RecordNotFound } from '../components/missingRecords';
import { describeOrderError } from '../components/refusals';
import { RequestErrorCodes, RequestFeedback } from '../components/RequestFeedback';
import { Announcement, StatePanel } from '../components/StatePanel';
import {
  AddressNote,
  ProductLines,
  SummaryCard,
  SummaryLayout,
  Total,
} from '../components/Summary';

const MINUTE = 60_000;
/** md: product and summary are next to each other. */
const TWO_COLUMNS = '(width >= 48rem)';

export function ReservationPage() {
  const { reservationId } = useParams();
  useDocumentTitle(isUuid(reservationId) ? 'Rezervasyon' : 'Rezervasyon bağlantısı geçersiz');
  return isUuid(reservationId) ? (
    <ReservationDetails key={reservationId} reservationId={reservationId} />
  ) : (
    <InvalidLink kind="reservation" />
  );
}

function ReservationDetails({ reservationId }: { reservationId: string }) {
  const query = useQuery(reservationQuery(reservationId));
  return (
    <>
      <Breadcrumb parent={CAMPAIGNS} current={query.data && 'Rezervasyon'} />
      <QueryView
        query={query}
        loadingLabel="Rezervasyon yükleniyor…"
        skeleton={<ReservationSkeleton />}
        errorTitle="Rezervasyon yüklenemedi"
        errorHeadingLevel={1}
        renderExpectedError={(error) =>
          hasErrorCode(error, 'RESERVATION_NOT_FOUND') ? (
            <RecordNotFound kind="Rezervasyon" />
          ) : null
        }
      >
        {(reservation) => <ReservationView reservation={reservation} />}
      </QueryView>
    </>
  );
}

function ReservationView({ reservation }: { reservation: Reservation }) {
  const { reservationId, campaignId, status, expiresAt, orderId, items } = reservation;
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const remaining = useRemainingTime(expiresAt);
  const isTwoColumns = useMediaQuery(TWO_COLUMNS);
  const order = useIdempotentRequest<string, Order>({
    request: (id) => ({ path: '/orders', body: { reservationId: id } }),
    // Replaced, so that "back" leads to the campaign and not to a reservation that is used up.
    onSuccess: ({ orderId: created }) => void navigate(orderPath(created), { replace: true }),
    // Whatever went wrong, the reservation tells what became of it, and names the order if there is one.
    onError: () =>
      void queryClient.invalidateQueries({ queryKey: reservationQuery(reservationId).queryKey }),
  });

  if (orderId !== null && (order.isPending || order.error !== null)) {
    // The answer is lost or late, or another tab was faster: this is the order all the same.
    return <Navigate to={orderPath(orderId)} replace />;
  }

  const isActive = status === 'ACTIVE';
  // By the clock of the server, which has the last word: a request on its way is waited for.
  const canOrder = isActive && (remaining > 0 || order.isPending);
  const isBusy = order.isPending || order.isSuccess;
  const currency = items[0]?.currency ?? 'TRY';
  const product = (
    <SummaryCard key="product" title={isActive ? 'Ayrılan ürün' : 'Rezervasyondaki ürün'}>
      <ProductLines lines={items.map((item) => ({ ...item, lineTotal: totalAmount([item]) }))} />
    </SummaryCard>
  );
  const summary = (
    <SummaryCard key="summary" title="Özet">
      <Total value={{ amount: totalAmount(items), currency }} />
      {isActive && (canOrder || order.error !== null) && (
        <div className="mt-5">
          <RequestFeedback
            message={order.error === null ? undefined : describeOrderError(order.error)}
            repeatReason={order.repeatReason}
          />
          {canOrder && (
            <>
              <Button
                className="w-full"
                aria-disabled={isBusy}
                onClick={isBusy ? undefined : () => order.submit(reservationId)}
              >
                {isBusy
                  ? 'Sipariş oluşturuluyor…'
                  : order.isOutcomeUnknown
                    ? 'Yeniden dene'
                    : 'Siparişi onayla'}
              </Button>
              <RequestErrorCodes error={order.error} />
              <p className="mt-3 text-body leading-normal text-content-muted">
                Ödeme simüle edilir: kart bilgisi istenmez, gerçek para çekilmez.
              </p>
              <AddressNote>
                Sayfadan ayrılırsanız bu adresle geri dönebilirsiniz; süre işlemeye devam eder.
              </AddressNote>
            </>
          )}
        </div>
      )}
      {isActive && (
        <TextLink to={`/campaigns/${campaignId}`} className="mt-2 text-body">
          Kampanyaya dön
        </TextLink>
      )}
    </SummaryCard>
  );
  return (
    <>
      <Announcement>{announce(status, remaining)}</Announcement>
      {isActive ? (
        <ActivePanel expiresAt={expiresAt} remaining={remaining} />
      ) : (
        <ClosedPanel reservation={reservation} />
      )}
      {/* On a phone the button must be in sight while the time runs, so the summary comes first. */}
      <SummaryLayout>
        {isActive && !isTwoColumns ? [summary, product] : [product, summary]}
      </SummaryLayout>
    </>
  );
}

const CHECKING = 'Rezervasyonun son durumu alınıyor…';

function ActivePanel({ expiresAt, remaining }: { expiresAt: string; remaining: number }) {
  const isOver = remaining === 0;
  return (
    <StatePanel
      isInverse
      title={isOver ? 'Onay süresi bitti' : 'Ürün sizin için ayrıldı'}
      state={isOver ? 'over' : 'active'}
      aside={
        !isOver && (
          <CountdownPanel
            isShort
            label="Onay için kalan süre"
            until={expiresAt}
            overLabel="Süre doldu"
          />
        )
      }
    >
      {isOver
        ? CHECKING
        : remaining > MINUTE
          ? 'Siparişi süre dolmadan onaylayın. Süre dolarsa ürün yeniden satışa açılır.'
          : 'Son bir dakika. Onaylamazsanız ürün yeniden satışa açılır.'}
    </StatePanel>
  );
}

interface ClosedState {
  icon: ReactNode;
  title: string;
  text: string;
  isSuccess?: boolean;
}

const CLOSED: Record<Exclude<Reservation['status'], 'ACTIVE'>, ClosedState> = {
  EXPIRED: {
    icon: <ClockIcon className="size-6" />,
    title: 'Rezervasyonun süresi doldu',
    text: 'Sipariş oluşturulmadı, ücret alınmadı. Ürün yeniden satışa açıldı; kampanya sürüyorsa yeniden rezervasyon yapabilirsiniz.',
  },
  PAYMENT_PENDING: {
    icon: <ReceiptIcon className="size-6" />,
    title: 'Bu rezervasyon siparişe dönüştü',
    text: 'Ödemenin sonucunu sipariş sayfasında görebilirsiniz.',
  },
  CONFIRMED: {
    icon: <CheckIcon className="size-6" />,
    title: 'Sipariş onaylandı',
    text: 'Bu rezervasyon siparişe dönüştü ve ödemesi tamamlandı.',
    isSuccess: true,
  },
  RELEASED: {
    icon: <AlertIcon className="size-6" />,
    title: 'Ödeme tamamlanamadı, ücret alınmadı',
    text: 'Ürün yeniden satışa açıldı. Kampanya sürüyorsa yeniden rezervasyon yapabilirsiniz.',
  },
};

function ClosedPanel({ reservation }: { reservation: Reservation }) {
  const { status, campaignId, orderId } = reservation;
  if (status === 'ACTIVE') {
    return null;
  }
  const { icon, title, text, isSuccess } = CLOSED[status];
  const isFree = status === 'EXPIRED' || status === 'RELEASED';
  return (
    <StatePanel
      icon={icon}
      isSuccess={isSuccess}
      title={title}
      state={status}
      aside={
        <div className="flex flex-col gap-element">
          {isFree && <ButtonLink to={`/campaigns/${campaignId}`}>Kampanyaya dön</ButtonLink>}
          {orderId !== null && (
            <ButtonLink to={orderPath(orderId)} variant={isFree ? 'secondary' : 'primary'}>
              Siparişi görüntüle
            </ButtonLink>
          )}
        </div>
      }
    >
      {text}
    </StatePanel>
  );
}

function announce(status: Reservation['status'], remaining: number): string {
  if (status !== 'ACTIVE') {
    return CLOSED[status].title;
  }
  if (remaining === 0) {
    return `Onay süresi bitti. ${CHECKING}`;
  }
  return remaining <= MINUTE ? 'Rezervasyonun bitmesine bir dakikadan az kaldı.' : '';
}
