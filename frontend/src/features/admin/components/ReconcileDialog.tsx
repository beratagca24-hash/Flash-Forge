import { useQueryClient } from '@tanstack/react-query';

import { formatMoney } from '../../../shared/lib/money';
import { invalidateRecords, type Reconciliation, reconcilePayment } from '../api/operations';
import { type AdminPayment, isOverdue } from '../api/records';
import { ActionDialog } from './ActionDialog';
import { ShortId } from './RecordId';

interface ReconcileDialogProps {
  payment: AdminPayment;
  onClose: () => void;
  onDone: (result: Reconciliation) => void;
}

/** Lets the backend ask the provider now instead of at the next check of its own (OPS-005). */
export function ReconcileDialog({ payment, onClose, onDone }: ReconcileDialogProps) {
  const queryClient = useQueryClient();
  const { paymentAttemptId, amount, currency } = payment;
  const isVoid = isOverdue(payment);
  return (
    <ActionDialog
      title={isVoid ? 'Ödemenin iptali istensin mi?' : 'Mutabakat tetiklensin mi?'}
      subject={
        <>
          {formatMoney({ amount, currency })} <ShortId id={paymentAttemptId} />
        </>
      }
      action={isVoid ? 'İptal iste' : 'Mutabakatı tetikle'}
      isDangerous={isVoid}
      pending={isVoid ? 'İptal isteniyor…' : 'Sorgulanıyor…'}
      pendingNote="Sağlayıcının yanıtı bekleniyor…"
      perform={() => reconcilePayment(paymentAttemptId)}
      errorTexts={{
        codes: {
          PAYMENT_NOT_RECONCILABLE:
            'Mutabakat yapılmadı: ödemenin sonucu artık belli. Pencereyi kapatıp güncel duruma bakın.',
          RECONCILIATION_IN_PROGRESS:
            'Bu ödemenin mutabakatı şu anda başka bir işlemde sürüyor. Yarım dakika sonra güncel duruma bakın.',
          PAYMENT_NOT_FOUND: 'Bu ödeme bulunamadı.',
        },
        unknownOutcome:
          'Mutabakatın tamamlanıp tamamlanmadığı bilinmiyor. Pencereyi kapatıp ödemenin durumuna bakın; hâlâ “Sonuç belirsiz” ise yeniden tetiklemek güvenlidir.',
      }}
      onDone={(result) => {
        invalidateRecords(queryClient);
        onDone(result);
      }}
      onFailed={() => invalidateRecords(queryClient)}
      onClose={onClose}
    >
      <p className="mt-2 leading-normal text-content-muted">
        {isVoid
          ? 'Mutabakat süresi geçtiği için sağlayıcıdan ödemeyi iptal etmesi istenir. İptal edilen ödeme geri alınamaz. Ödeme sağlayıcıda zaten sonuçlanmışsa o sonuç geçerli olur.'
          : 'Ödemenin sonucu sağlayıcıya hemen sorulur. Sağlayıcı ödemeyi hiç almamışsa aynı kimlikle yeniden gönderilir; ikinci bir ödeme oluşmaz. Mutabakat süresi bu sırada dolarsa ödemenin iptali istenir.'}
      </p>
      <p className="mt-2 leading-normal text-content-muted">
        Başarılı sonuç siparişi onaylar. Başarısız veya iptal edilen ödemede sipariş kapanır ve
        ayrılan stok serbest kalır.
      </p>
    </ActionDialog>
  );
}
