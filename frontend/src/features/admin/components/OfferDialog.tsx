import { useQuery } from '@tanstack/react-query';
import { type SubmitEvent, useEffect, useRef, useState } from 'react';

import { hasErrorCode } from '../../../shared/api/errors';
import { Button } from '../../../shared/components/Button';
import { TextField } from '../../../shared/components/fields';
import { SearchIcon } from '../../../shared/components/icons';
import { QueryView } from '../../../shared/components/QueryView';
import { Skeleton } from '../../../shared/components/Skeleton';
import { useSingleMutation } from '../../../shared/hooks/useSingleMutation';
import { compareAmounts, formatAmount, formatMoney, parseAmount } from '../../../shared/lib/money';
import { type OfferTerms, putOffer } from '../api/campaigns';
import { type KnownProduct, productSearchQuery } from '../api/products';
import { Dialog, DialogActions } from './Dialog';
import { FormMessage, onlyErrors, readForm, useFormErrors } from './forms';
import { ProductCell } from './ProductCell';
import { AMOUNT_ERROR } from './ProductForm';

export interface Offer extends OfferTerms {
  product: KnownProduct;
}

type OfferField = 'salePrice' | 'limit';

const MAX_LIMIT = 2_147_483_647;

interface OfferDialogProps {
  campaignId: string;
  /** The offer to change; left out to add a product. */
  offer?: Offer | undefined;
  onClose: () => void;
  onSaved: (offer: Offer) => void;
  /** The campaign may have another state than the page shows. */
  onFailed: () => void;
}

/** Adds a product to a campaign or changes its price and limit: first the product, then the terms. */
export function OfferDialog({ campaignId, offer, onClose, onSaved, onFailed }: OfferDialogProps) {
  const [product, setProduct] = useState<KnownProduct | undefined>(offer?.product);
  const errors = useFormErrors<OfferField>();
  const saving = useSingleMutation({
    mutationFn: ({ product: { id }, ...terms }: Offer) => putOffer(campaignId, id, terms),
    onSuccess: ({ salePrice, maxQuantityPerCustomer }, { product: chosen }) =>
      onSaved({ product: chosen, salePrice, maxQuantityPerCustomer }),
    onError: (error) => {
      onFailed();
      errors.showFailure(
        error,
        {
          codes: {
            VALIDATION_FAILED:
              'Kampanya fiyatı ürünün normal fiyatını aşamaz. Fiyat uygunsa müşteri sınırını boş bırakıp yeniden deneyin.',
            CAMPAIGN_INVALID_TRANSITION: 'Kampanya sona ermiş; ürünleri değiştirilemez.',
            CAMPAIGN_NOT_FOUND: 'Bu kampanya bulunamadı.',
            PRODUCT_NOT_FOUND: 'Bu ürün bulunamadı.',
          },
          unknownOutcome:
            'Ürünün kaydedilip kaydedilmediği bilinmiyor. Yeniden göndermek güvenlidir: aynı değerler yazılır.',
        },
        hasErrorCode(error, 'VALIDATION_FAILED') ? 'salePrice' : undefined,
      );
    },
  });

  function chooseOther() {
    errors.clear();
    setProduct(undefined);
  }

  return (
    <Dialog
      title={offer === undefined ? 'Kampanyaya ürün ekle' : 'Kampanya ürününü değiştir'}
      isBusy={saving.isPending}
      onClose={onClose}
    >
      {product === undefined ? (
        <>
          <ProductSearch onChoose={setProduct} />
          <DialogActions>
            <Button variant="secondary" onClick={onClose}>
              Vazgeç
            </Button>
          </DialogActions>
        </>
      ) : (
        <TermsForm
          product={product}
          offer={offer}
          errors={errors}
          isPending={saving.isPending}
          onClose={onClose}
          onChooseOther={offer === undefined ? chooseOther : undefined}
          onSubmit={(terms) => saving.submit({ product, ...terms })}
        />
      )}
    </Dialog>
  );
}

function ProductSearch({ onChoose }: { onChoose: (product: KnownProduct) => void }) {
  const [text, setText] = useState('');
  const query = useQuery(productSearchQuery(text));

  return (
    <>
      <form
        role="search"
        onSubmit={(event) => setText(readForm(event)('product'))}
        className="mt-4 mb-8 flex items-end gap-3"
      >
        <TextField
          label="Ürün adı, kodu veya kimliği"
          name="product"
          autoComplete="off"
          maxLength={100}
          className="min-w-0 flex-1"
        />
        <Button type="submit" variant="secondary">
          <SearchIcon />
          Ara
        </Button>
      </form>
      <QueryView
        query={query}
        loadingLabel="Ürünler yükleniyor…"
        skeleton={
          <div className="flex flex-col gap-3">
            {[1, 2, 3].map((row) => (
              <Skeleton key={row} className="h-14" />
            ))}
          </div>
        }
        errorTitle="Ürünler yüklenemedi"
        errorHeadingLevel={2}
      >
        {({ items, totalElements }) => (
          <>
            {items.length === 0 ? (
              <p className="leading-normal">
                Ürün bulunamadı. Satışta olmayan ürünler yalnızca kimlikleriyle bulunur.
              </p>
            ) : (
              <ul aria-label="Bulunan ürünler" className="divide-y divide-line">
                {items.map((product) => (
                  <li key={product.id} className="flex items-center justify-between gap-4 py-3">
                    <div className="min-w-0">
                      <ProductCell
                        name={product.name}
                        sku={product.sku}
                        {...(product.status !== 'ACTIVE' && { status: product.status })}
                      />
                    </div>
                    <Button
                      variant="secondary"
                      size="sm"
                      aria-label={`Seç: ${product.name}`}
                      onClick={() => onChoose(product)}
                    >
                      Seç
                    </Button>
                  </li>
                ))}
              </ul>
            )}
            {totalElements > items.length && (
              <p className="mt-3 text-body-sm text-content-muted">
                {totalElements} üründen ilk {items.length} tanesi. Aramayı daraltın.
              </p>
            )}
          </>
        )}
      </QueryView>
    </>
  );
}

interface TermsFormProps {
  product: KnownProduct;
  offer: Offer | undefined;
  errors: ReturnType<typeof useFormErrors<OfferField>>;
  isPending: boolean;
  onClose: () => void;
  onChooseOther: (() => void) | undefined;
  onSubmit: (terms: OfferTerms) => void;
}

function TermsForm(props: TermsFormProps) {
  const { product, offer, errors, isPending, onClose, onChooseOther, onSubmit } = props;
  const { formRef, messageRef, problem, showFieldErrors } = errors;
  const { unitPrice, currency } = product;
  const priceRef = useRef<HTMLInputElement>(null);

  // The button that chose the product is gone.
  useEffect(() => priceRef.current?.focus(), []);

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    const read = readForm(event);
    const salePrice = parseAmount(read('salePrice'));
    const limit = read('limit');
    const isLimitValid =
      limit === '' ||
      (/^\d{1,10}$/.test(limit) && Number(limit) >= 1 && Number(limit) <= MAX_LIMIT);
    const hasErrors = showFieldErrors(
      onlyErrors({
        salePrice: priceError(salePrice),
        limit: isLimitValid ? undefined : '1 veya daha büyük bir tam sayı girin, ya da boş bırakın.',
      }),
    );
    if (!hasErrors && salePrice !== undefined) {
      onSubmit({ salePrice, maxQuantityPerCustomer: limit === '' ? null : Number(limit) });
    }
  }

  function priceError(salePrice: ReturnType<typeof parseAmount>): string | undefined {
    if (salePrice === undefined) {
      return AMOUNT_ERROR;
    }
    if (compareAmounts(salePrice, '0') <= 0) {
      return 'Kampanya fiyatı 0’dan büyük olmalı.';
    }
    return unitPrice !== undefined && compareAmounts(salePrice, unitPrice) > 0
      ? 'Kampanya fiyatı normal fiyattan yüksek olamaz.'
      : undefined;
  }

  return (
    <form ref={formRef} noValidate onSubmit={handleSubmit} className="mt-4 flex flex-col gap-4">
      <div className="flex items-center justify-between gap-4 rounded-control bg-canvas px-4 py-3">
        <div className="min-w-0">
          <ProductCell name={product.name} sku={product.sku} />
          <p className="mt-1">
            {unitPrice === undefined || currency === undefined
              ? 'Normal fiyatı gösterilemiyor: ürün satışta değil.'
              : `Normal fiyat: ${formatMoney({ amount: unitPrice, currency })}`}
          </p>
        </div>
        {onChooseOther !== undefined && !isPending && (
          <Button
            variant="secondary"
            size="sm"
            className="shrink-0 whitespace-nowrap"
            onClick={onChooseOther}
          >
            Başka ürün
          </Button>
        )}
      </div>
      <FormMessage problem={problem} messageRef={messageRef} />
      <TextField
        ref={priceRef}
        label="Kampanya fiyatı"
        name="salePrice"
        inputMode="decimal"
        autoComplete="off"
        aria-required
        defaultValue={offer && formatAmount(offer.salePrice)}
        error={problem.fields.salePrice}
        hint="Ürünün para biriminde. Örnek: 899,90"
      />
      <TextField
        label="Müşteri başına en fazla adet"
        name="limit"
        inputMode="numeric"
        autoComplete="off"
        isOptional
        defaultValue={offer?.maxQuantityPerCustomer ?? ''}
        error={problem.fields.limit}
        hint="Boş bırakırsanız sınır olmaz."
      />
      <DialogActions>
        <Button
          variant="secondary"
          aria-disabled={isPending}
          onClick={isPending ? undefined : onClose}
        >
          Vazgeç
        </Button>
        <Button type="submit" aria-disabled={isPending}>
          {isPending ? 'Kaydediliyor…' : 'Ürünü kaydet'}
        </Button>
      </DialogActions>
    </form>
  );
}
