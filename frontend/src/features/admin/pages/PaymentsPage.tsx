import { useState } from 'react';

import { Button, ButtonLink, TextLink } from '../../../shared/components/Button';
import { DateTime } from '../../../shared/components/DateTime';
import { PageHeading } from '../../../shared/components/PageHeading';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { formatMoney } from '../../../shared/lib/money';
import { listAddress } from '../api/adminList';
import type { Reconciliation } from '../api/operations';
import { type AdminPayment, isOverdue, PAYMENTS } from '../api/records';
import { OVERDUE, PAYMENT_STATUSES } from '../api/statuses';
import { AdminList } from '../components/AdminList';
import type { Column } from '../components/DataTable';
import { Details, StateNote } from '../components/Details';
import { FilterTabs, type FilterView } from '../components/FilterTabs';
import { Notice } from '../components/forms';
import { ReconcileDialog } from '../components/ReconcileDialog';
import { FullId, ShortId } from '../components/RecordId';
import { RefreshButton } from '../components/RefreshButton';
import { StatusBadge } from '../components/StatusBadge';

const COLUMNS: Column<AdminPayment>[] = [
  { header: 'Ödeme', cell: ({ paymentAttemptId }) => <ShortId id={paymentAttemptId} /> },
  {
    header: 'Durum',
    cell: (payment) => (
      <span className="inline-flex flex-wrap gap-1">
        <StatusBadge look={PAYMENT_STATUSES[payment.status]} />
        {isOverdue(payment) && <StatusBadge look={OVERDUE} />}
      </span>
    ),
    isStatus: true,
  },
  {
    header: 'Tutar',
    cell: ({ amount, currency }) => formatMoney({ amount, currency }),
    isNumeric: true,
  },
  {
    header: 'Mutabakat denemesi',
    cell: ({ reconcileAttempts }) => reconcileAttempts,
    isNumeric: true,
    isSecondary: true,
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

const VIEWS: FilterView[] = [
  { label: 'Tümü', filters: {} },
  { label: 'Sonucu belirsiz', filters: { status: 'UNKNOWN' } },
  { label: 'Gecikmiş', filters: { status: 'UNKNOWN', overdue: 'true' } },
];

interface Reconciled {
  payment: AdminPayment;
  result: Reconciliation;
}

export function PaymentsPage() {
  useDocumentTitle('Ödemeler');
  const [selected, setSelected] = useState<AdminPayment | null>(null);
  const [reconciled, setReconciled] = useState<Reconciled | null>(null);

  /** The last result goes: after a failure, it would read as the result of this payment. */
  function handleReconcile(payment: AdminPayment) {
    setReconciled(null);
    setSelected(payment);
  }

  function handleDone(payment: AdminPayment, result: Reconciliation) {
    setSelected(null);
    setReconciled({ payment, result });
  }

  return (
    <>
      <PageHeading>Ödemeler</PageHeading>
      {reconciled !== null && <ReconciledNotice {...reconciled} />}
      <FilterTabs
        label="Ödeme görünümleri"
        definition={PAYMENTS}
        path="/admin/payments"
        views={VIEWS}
      />
      <AdminList
        definition={PAYMENTS}
        noun="ödeme"
        title="Ödemeler"
        empty={{
          title: 'Henüz ödeme yok',
          text: 'Her sipariş için bir ödeme denemesi burada listelenir.',
          action: (
            <ButtonLink to="/admin/orders" variant="secondary">
              Siparişlere git
            </ButtonLink>
          ),
        }}
        columns={COLUMNS}
        rowKey={({ paymentAttemptId }) => paymentAttemptId}
        rowName={({ paymentAttemptId }) => paymentAttemptId}
        details={(payment) => (
          <PaymentDetails payment={payment} onReconcile={() => handleReconcile(payment)} />
        )}
      />
      {selected !== null && (
        <ReconcileDialog
          payment={selected}
          onClose={() => setSelected(null)}
          onDone={(result) => handleDone(selected, result)}
        />
      )}
    </>
  );
}

const RESULTS = {
  SUCCEEDED: { tone: 'success', title: 'Ödeme başarılı.', text: 'Sipariş onaylandı.' },
  FAILED: {
    tone: 'info',
    title: 'Ödeme başarısız.',
    text: 'Sipariş kapandı, ayrılan stok serbest bırakıldı.',
  },
  VOIDED: {
    tone: 'info',
    title: 'Ödeme iptal edildi.',
    text: 'Sipariş kapandı, ayrılan stok serbest bırakıldı.',
  },
  STILL_UNKNOWN: {
    tone: 'warning',
    title: 'Sonuç hâlâ belirsiz.',
    text: 'Kesin bir sonuç kaydedilmedi; ürün ayrılmış kalır.',
  },
} as const;

function ReconciledNotice({ payment, result }: Reconciled) {
  const { tone, title, text } = RESULTS[result.outcome];
  return (
    <Notice tone={tone}>
      <p>
        <span className="font-semibold">{title}</span> {formatMoney(payment)}{' '}
        <ShortId id={payment.paymentAttemptId} />: {text}
        {result.nextReconcileAt !== null && (
          <>
            {' '}
            Sistem en erken <DateTime instant={result.nextReconcileAt} /> zamanında yeniden sorar.
          </>
        )}
      </p>
      <TextLink
        to={listAddress('/admin/payments', { orderId: payment.orderId })}
        className="-my-1.5"
      >
        Ödemeyi göster
      </TextLink>
    </Notice>
  );
}

interface PaymentDetailsProps {
  payment: AdminPayment;
  onReconcile: () => void;
}

function UnknownNote({ payment, onReconcile }: PaymentDetailsProps) {
  const { nextReconcileAt } = payment;
  return (
    <StateNote
      action={
        <>
          <Button
            variant="secondary"
            size="sm"
            className="max-md:min-h-11"
            onClick={onReconcile}
          >
            Mutabakatı tetikle
          </Button>
          <RefreshButton definition={PAYMENTS} />
        </>
      }
    >
      Ödemenin kesin sonucu henüz yok; ürün ayrılmış kalır.{' '}
      {isOverdue(payment) ? (
        <>
          Mutabakat süresi geçti: sistem ödemeyi sağlayıcıda iptal etmeyi dener. Bu kayıt burada
          kalıyorsa mutabakatı elle tetikleyin.
        </>
      ) : (
        <>
          Sistem sonucu kendisi yeniden sorar
          {nextReconcileAt !== null && (
            <>
              {' '}
              (en erken <DateTime instant={nextReconcileAt} />)
            </>
          )}
          ; beklemeden de tetikleyebilirsiniz.
        </>
      )}
    </StateNote>
  );
}

function PaymentDetails({ payment, onReconcile }: PaymentDetailsProps) {
  const { paymentAttemptId, orderId } = payment;
  const isUnknown = payment.status === 'UNKNOWN';
  return (
    <Details
      note={isUnknown && <UnknownNote payment={payment} onReconcile={onReconcile} />}
      items={[
        { label: 'Ödeme kimliği', value: <FullId id={paymentAttemptId} />, isId: true },
        { label: 'Sipariş kimliği', value: <FullId id={orderId} />, isId: true },
        { label: 'Sağlayıcı', value: payment.provider },
        { label: 'Ödeme denemesi', value: payment.attemptNumber },
        { label: 'Sağlayıcıya gönderim', value: payment.authorizeRequestCount },
        { label: 'İlk gönderim', value: time(payment.authorizationStartedAt) },
        { label: 'Mutabakat denemesi', value: payment.reconcileAttempts },
        // The API keeps the last planned time of a finished payment.
        { label: 'Sonraki mutabakat', value: isUnknown ? time(payment.nextReconcileAt) : null },
        { label: 'Mutabakat son tarihi', value: time(payment.reconcileDeadlineAt) },
        { label: 'Güncellenme', value: <DateTime instant={payment.updatedAt} /> },
        { label: 'Ret nedeni', value: code(payment.failureCode) },
        { label: 'Son mutabakat yanıtı', value: code(payment.lastReconcileError), isWide: true },
      ]}
      links={[
        { to: listAddress('/admin/payments', { orderId }), label: 'Siparişin ödemeleri' },
        { to: listAddress('/admin/events', { aggregateId: paymentAttemptId }), label: 'Olaylar' },
      ]}
    />
  );
}

function time(instant: string | null) {
  return instant === null ? null : <DateTime instant={instant} />;
}

function code(value: string | null) {
  return value === null ? null : <span className="font-mono">{value}</span>;
}
