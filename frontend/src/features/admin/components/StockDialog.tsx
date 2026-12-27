import { useQueryClient } from '@tanstack/react-query';
import { type SubmitEvent, useState } from 'react';

import { hasErrorCode } from '../../../shared/api/errors';
import { Button } from '../../../shared/components/Button';
import { ChoiceField, TextAreaField, TextField } from '../../../shared/components/fields';
import { useIdempotentRequest } from '../../../shared/hooks/useIdempotentRequest';
import { invalidateProducts, type StockAdjustment, type StockRow } from '../api/products';
import { Dialog, DialogActions } from './Dialog';
import { FormMessage, onlyErrors, RepeatNotice, textError, useFormErrors } from './forms';

const MAX_REASON_LENGTH = 500;
/** The API's delta is a 32-bit integer. */
const MAX_QUANTITY = 2_147_483_647;

interface StockDialogProps {
  stock: StockRow;
  onClose: () => void;
  onAdjusted: (adjustment: StockAdjustment) => void;
}

/** Adds stock to a product or removes some, with a reason (INV-003). */
export function StockDialog({ stock, onClose, onAdjusted }: StockDialogProps) {
  const queryClient = useQueryClient();
  const { formRef, messageRef, problem, showFieldErrors, showFailure } = useFormErrors<
    'quantity' | 'reason'
  >();
  const [direction, setDirection] = useState<1 | -1>(1);
  const [quantity, setQuantity] = useState('');
  const [reason, setReason] = useState('');
  const adjustment = useIdempotentRequest<{ delta: number; reason: string }, StockAdjustment>({
    request: (body) => ({ path: `/admin/inventory/${stock.productId}/adjustments`, body }),
    onSuccess: (result) => {
      invalidateProducts(queryClient);
      onAdjusted(result);
    },
    onError: (error) => {
      // The numbers in the list may be outdated: after a conflict, or if it was applied after all.
      invalidateProducts(queryClient);
      showFailure(
        error,
        {
          codes: {
            INVENTORY_ADJUSTMENT_CONFLICT:
              'Bu kadar düşülemez: eldeki stok, rezervasyonlara ayrılan adedin altına inemez.',
            PRODUCT_NOT_FOUND: 'Bu ürün bulunamadı. Listeyi yenileyin.',
          },
          unknownOutcome:
            'Düzeltmenin uygulanıp uygulanmadığı bilinmiyor. Yeniden denemek güvenlidir: stok yalnızca bir kez değişir.',
        },
        hasErrorCode(error, 'INVENTORY_ADJUSTMENT_CONFLICT') ? 'quantity' : undefined,
      );
    },
  });

  const count = /^\d{1,10}$/.test(quantity.trim()) ? Number(quantity) : 0;
  const isValidCount = count >= 1 && count <= MAX_QUANTITY;
  const newStock = stock.onHand + direction * count;
  // Until it is known whether the action was applied, only the same one can be repeated.
  const isLocked = adjustment.isPending || adjustment.isOutcomeUnknown;

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const hasErrors = showFieldErrors(
      onlyErrors({
        quantity: isValidCount ? undefined : 'Adedi 1 veya daha büyük bir tam sayı olarak girin.',
        reason: textError(reason.trim(), 'Gerekçeyi', MAX_REASON_LENGTH),
      }),
    );
    if (!hasErrors) {
      adjustment.submit({ delta: direction * count, reason: reason.trim() });
    }
  }

  return (
    <Dialog title="Stok düzelt" isBusy={adjustment.isPending} onClose={onClose}>
      <p className="mt-1 wrap-anywhere text-content-muted">
        {stock.name} ({stock.sku})
      </p>
      <dl className="mt-4 grid grid-cols-3 gap-2 rounded-control bg-canvas px-4 py-3">
        <Amount label="Eldeki" value={stock.onHand} />
        <Amount label="Ayrılan" value={stock.reserved} />
        <Amount label="Kullanılabilir" value={stock.available} />
      </dl>
      <form ref={formRef} noValidate onSubmit={handleSubmit} className="mt-4 flex flex-col gap-4">
        <FormMessage problem={problem} messageRef={messageRef} />
        <fieldset>
          <legend className="text-body">İşlem</legend>
          <div className="flex gap-6">
            <ChoiceField
              type="radio"
              name="direction"
              checked={direction === 1}
              // The chosen one keeps its look: it tells what is repeated.
              disabled={isLocked && direction !== 1}
              onChange={() => setDirection(1)}
            >
              Stok ekle
            </ChoiceField>
            <ChoiceField
              type="radio"
              name="direction"
              checked={direction === -1}
              disabled={isLocked && direction !== -1}
              onChange={() => setDirection(-1)}
            >
              Stok düş
            </ChoiceField>
          </div>
        </fieldset>
        <TextField
          label="Adet"
          name="quantity"
          inputMode="numeric"
          autoComplete="off"
          aria-required
          readOnly={isLocked}
          value={quantity}
          onChange={({ target }) => setQuantity(target.value)}
          error={problem.fields.quantity}
          hint={
            isValidCount && newStock >= 0
              ? `Eldeki stok ${stock.onHand} iken ${newStock} olur.`
              : 'Eldeki stoğa eklenecek veya ondan düşülecek adet.'
          }
        />
        <TextAreaField
          label="Gerekçe"
          name="reason"
          aria-required
          readOnly={isLocked}
          value={reason}
          onChange={({ target }) => setReason(target.value)}
          error={problem.fields.reason}
          hint={`Denetim kaydına yazılır. En fazla ${MAX_REASON_LENGTH} karakter.`}
        />
        <DialogActions>
          <RepeatNotice reason={adjustment.repeatReason} />
          <Button
            variant="secondary"
            aria-disabled={adjustment.isPending}
            onClick={adjustment.isPending ? undefined : onClose}
          >
            {adjustment.isOutcomeUnknown ? 'Kapat' : 'Vazgeç'}
          </Button>
          <Button type="submit" aria-disabled={adjustment.isPending}>
            {adjustment.isPending
              ? 'Kaydediliyor…'
              : adjustment.isOutcomeUnknown
                ? 'Yeniden dene'
                : 'Stoğu düzelt'}
          </Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}

function Amount({ label, value }: { label: string; value: number }) {
  return (
    <div>
      <dt className="text-body-sm text-content-muted">{label}</dt>
      <dd className="mt-0.5 text-heading font-semibold tabular-nums">{value}</dd>
    </div>
  );
}
