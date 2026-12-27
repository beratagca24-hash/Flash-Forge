import { useQuery } from '@tanstack/react-query';
import { type ReactNode, useState } from 'react';
import { useParams } from 'react-router';

import { hasErrorCode } from '../../../shared/api/errors';
import { Breadcrumb } from '../../../shared/components/Breadcrumb';
import { Button, ButtonLink } from '../../../shared/components/Button';
import { AlertIcon, CheckIcon, ClockIcon, RefreshIcon } from '../../../shared/components/icons';
import { QueryView } from '../../../shared/components/QueryView';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { isUuid } from '../../../shared/lib/uuid';
import { CAMPAIGNS, InvalidLink } from '../../storefront/components/missingPages';
import {
  type Order,
  orderQuery,
  paymentCheckDelay,
  type PaymentStatus,
  reservationQuery,
} from '../api/checkout';
import { OrderSkeleton } from '../components/CheckoutSkeleton';
import { RecordNotFound } from '../components/missingRecords';
import { Announcement, StatePanel } from '../components/StatePanel';
import {
  AddressNote,
  ProductLines,
  SummaryCard,
  SummaryLayout,
  Total,
} from '../components/Summary';

interface PaymentState {
  icon: ReactNode;
  isSuccess?: boolean;
  title: string;
  text: string;
  /** In the summary, below the total. */
  name: string;
}

const NOT_PAID: PaymentState = {
  icon: <AlertIcon className="size-6" />,
  title: 'Ödeme tamamlanamadı, ücret alınmadı',
  text: 'Ürün yeniden satışa açıldı. Kampanya sürüyorsa yeni bir rezervasyon yapabilirsiniz.',
  name: 'Tamamlanamadı',
};

/** FrontendArchitecture.md §6.3. VOIDED and FAILED mean the same for the customer. */
const PAYMENT: Record<PaymentStatus, PaymentState> = {
  PENDING: {
    icon: <RefreshIcon className="size-6 motion-safe:animate-spin" />,
    title: 'Ödeme işleniyor',
    text: 'Siparişiniz alındı. Sonuç birkaç saniye içinde burada görünür; sayfayı yenilemeniz gerekmez.',
    name: 'İşleniyor',
  },
  UNKNOWN: {
    icon: <ClockIcon className="size-6" />,
    title: 'Ödeme doğrulanıyor',
    text: 'Bu işlem birkaç dakika sürebilir. Ürün sizin için ayrılmış durumda; yeniden sipariş vermeyin. Sonuç bu sayfada kendiliğinden görünür, isterseniz ayrılıp daha sonra dönebilirsiniz.',
    name: 'Doğrulanıyor',
  },
  SUCCEEDED: {
    icon: <CheckIcon className="size-6" />,
    isSuccess: true,
    title: 'Sipariş onaylandı',
    text: 'Ödeme tamamlandı; yapmanız gereken başka bir işlem yok.',
    name: 'Tamamlandı',
  },
  FAILED: NOT_PAID,
  VOIDED: NOT_PAID,
};

const STILL_PENDING: PaymentState = {
  ...PAYMENT.PENDING,
  icon: <ClockIcon className="size-6" />,
  text: 'Ödemenin sonucu beklenenden uzun sürüyor, bu yüzden otomatik kontrol durdu. Son durumu yenileyerek görebilirsiniz; yeniden sipariş vermeyin.',
};

export function OrderPage() {
  const { orderId } = useParams();
  return isUuid(orderId) ? <OrderDetails key={orderId} orderId={orderId} /> : <InvalidOrderLink />;
}

function InvalidOrderLink() {
  useDocumentTitle('Sipariş bağlantısı geçersiz');
  return <InvalidLink kind="order" />;
}

function OrderDetails({ orderId }: { orderId: string }) {
  const [checkedSince, setCheckedSince] = useState(() => Date.now());
  const query = useQuery({
    ...orderQuery(orderId),
    // Not in a hidden tab, which is the default of TanStack Query; coming back asks at once.
    refetchInterval: ({ state }) => paymentCheckDelay(state, checkedSince),
  });
  const { data: order } = query;
  const isPaused =
    order?.paymentStatus === 'PENDING' && paymentCheckDelay(query, checkedSince) === false;
  const payment = order && (isPaused ? STILL_PENDING : PAYMENT[order.paymentStatus]);
  // Also seen when the user is on another tab.
  useDocumentTitle(order && payment ? `${payment.title}: ${order.orderNumber}` : 'Sipariş');

  async function checkNow() {
    setCheckedSince(Date.now());
    await query.refetch();
  }

  return (
    <>
      <Breadcrumb parent={CAMPAIGNS} current={order && `Sipariş ${order.orderNumber}`} />
      <QueryView
        query={query}
        loadingLabel="Sipariş yükleniyor…"
        skeleton={<OrderSkeleton />}
        errorTitle="Sipariş yüklenemedi"
        errorHeadingLevel={1}
        renderExpectedError={(error) =>
          hasErrorCode(error, 'ORDER_NOT_FOUND') ? <RecordNotFound kind="Sipariş" /> : null
        }
      >
        {(loaded) =>
          payment && (
            <OrderView
              order={loaded}
              payment={payment}
              isPaused={isPaused}
              isOutdated={query.isError}
              onCheck={checkNow}
            />
          )
        }
      </QueryView>
    </>
  );
}

interface OrderViewProps {
  order: Order;
  payment: PaymentState;
  isPaused: boolean;
  /** The notice above the page says so and has the button to try again. */
  isOutdated: boolean;
  onCheck: () => Promise<void>;
}

function OrderView({ order, payment, isPaused, isOutdated, onCheck }: OrderViewProps) {
  const { orderNumber, reservationId, paymentStatus, totalAmount, currency, items } = order;
  return (
    <>
      <Announcement>{isPaused ? payment.text : payment.title}</Announcement>
      <StatePanel
        icon={payment.icon}
        isSuccess={payment.isSuccess}
        title={payment.title}
        state={`${isPaused ? 'PAUSED' : paymentStatus} ${isOutdated}`}
        aside={
          payment === NOT_PAID ? (
            <CampaignLink reservationId={reservationId} />
          ) : paymentStatus === 'SUCCEEDED' ? (
            <ButtonLink to="/" variant="secondary">
              Aktif kampanyalara göz at
            </ButtonLink>
          ) : (
            !isOutdated &&
            (isPaused || paymentStatus === 'UNKNOWN') && <CheckButton onCheck={onCheck} />
          )
        }
      >
        {payment.text}
      </StatePanel>
      <SummaryLayout>
        <SummaryCard title="Sipariş edilen ürün">
          <ProductLines lines={items.map((item) => ({ ...item, currency }))} />
        </SummaryCard>
        <SummaryCard title="Özet">
          <dl className="mt-4 flex flex-col gap-3 text-body">
            <Fact name="Sipariş numarası">
              <span className="select-all">{orderNumber}</span>
            </Fact>
            <Fact name="Ödeme (simülasyon)">{payment.name}</Fact>
          </dl>
          <Total value={{ amount: totalAmount, currency }} />
          <p className="mt-4 text-body leading-normal text-content-muted">
            Ödeme simüle edilir; gerçek para çekilmez.
          </p>
          {payment !== NOT_PAID && (
            <AddressNote>
              Sipariş listesi olmadığı için bu sayfanın adresini kaydedin; siparişinize onunla geri
              dönersiniz.
            </AddressNote>
          )}
        </SummaryCard>
      </SummaryLayout>
    </>
  );
}

function Fact({ name, children }: { name: string; children: ReactNode }) {
  return (
    <div className="flex flex-wrap justify-between gap-x-4 gap-y-1">
      <dt className="text-content-muted">{name}</dt>
      <dd className="font-semibold">{children}</dd>
    </div>
  );
}

function CheckButton({ onCheck }: { onCheck: () => Promise<void> }) {
  const [isChecking, setIsChecking] = useState(false);

  async function handleClick() {
    setIsChecking(true);
    await onCheck();
    setIsChecking(false);
  }

  return (
    <Button
      variant="secondary"
      aria-disabled={isChecking}
      onClick={isChecking ? undefined : () => void handleClick()}
    >
      <RefreshIcon />
      {isChecking ? 'Yenileniyor…' : 'Yenile'}
    </Button>
  );
}

/** An order does not name its campaign; its reservation does. Until then the link leads to all. */
function CampaignLink({ reservationId }: { reservationId: string }) {
  const { data } = useQuery(reservationQuery(reservationId));
  return (
    <ButtonLink to={data ? `/campaigns/${data.campaignId}` : '/'}>Kampanyaya dön</ButtonLink>
  );
}
