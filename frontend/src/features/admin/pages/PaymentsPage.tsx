import { serverClock } from '../../../shared/api/serverClock';
import { ButtonLink } from '../../../shared/components/Button';
import { DateTime } from '../../../shared/components/DateTime';
import { PageHeading } from '../../../shared/components/PageHeading';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { formatMoney } from '../../../shared/lib/money';
import { listAddress } from '../api/adminList';
import { type AdminPayment, PAYMENTS } from '../api/records';
import { OVERDUE, PAYMENT_STATUSES } from '../api/statuses';
import { AdminList } from '../components/AdminList';
import type { Column } from '../components/DataTable';
import { Details } from '../components/Details';
import { FullId, ShortId } from '../components/RecordId';
import { StatusBadge } from '../components/StatusBadge';

/** The rule of the overdue filter (Architecture.md §6.10), by the server's clock. */
function isOverdue({ status, reconcileDeadlineAt }: AdminPayment): boolean {
  return (
    status === 'UNKNOWN' &&
    reconcileDeadlineAt !== null &&
    Date.parse(reconcileDeadlineAt) < serverClock.now()
  );
}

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

export function PaymentsPage() {
  useDocumentTitle('Ödemeler');
  return (
    <>
      <PageHeading>Ödemeler</PageHeading>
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
        details={(payment) => <PaymentDetails payment={payment} />}
      />
    </>
  );
}

function PaymentDetails({ payment }: { payment: AdminPayment }) {
  const { paymentAttemptId, orderId } = payment;
  return (
    <Details
      items={[
        { label: 'Ödeme kimliği', value: <FullId id={paymentAttemptId} />, isId: true },
        { label: 'Sipariş kimliği', value: <FullId id={orderId} />, isId: true },
        { label: 'Sağlayıcı', value: payment.provider },
        { label: 'Ödeme denemesi', value: payment.attemptNumber },
        { label: 'Sağlayıcıya gönderim', value: payment.authorizeRequestCount },
        { label: 'İlk gönderim', value: time(payment.authorizationStartedAt) },
        { label: 'Mutabakat denemesi', value: payment.reconcileAttempts },
        { label: 'Sonraki mutabakat', value: time(payment.nextReconcileAt) },
        { label: 'Mutabakat son tarihi', value: time(payment.reconcileDeadlineAt) },
        { label: 'Güncellenme', value: <DateTime instant={payment.updatedAt} /> },
        { label: 'Ret nedeni', value: code(payment.failureCode) },
        { label: 'Son mutabakat hatası', value: code(payment.lastReconcileError), isWide: true },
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
