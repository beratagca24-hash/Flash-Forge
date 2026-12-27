import type { ReactNode, SubmitEvent } from 'react';

import { hasErrorCode } from '../../../shared/api/errors';
import type { DecimalString } from '../../../shared/api/types';
import { Button } from '../../../shared/components/Button';
import { SelectField, TextAreaField, TextField } from '../../../shared/components/fields';
import { useSingleMutation } from '../../../shared/hooks/useSingleMutation';
import { formatAmount, parseAmount } from '../../../shared/lib/money';
import {
  type AdminProduct,
  createProduct,
  type KnownProduct,
  type NewProduct,
  type ProductChanges,
  updateProduct,
} from '../api/products';
import { PRODUCT_STATUSES, type ProductStatus } from '../api/statuses';
import {
  type FieldErrors,
  FormMessage,
  onlyErrors,
  readForm,
  textError,
  useFormErrors,
} from './forms';

const MAX_SKU_LENGTH = 64;
const MAX_NAME_LENGTH = 200;
export const AMOUNT_ERROR =
  'Tutarı 1.299,90 biçiminde girin: kuruş için virgül, en fazla 10 basamak ve 2 ondalık.';

export function FormPanel({ children }: { children: ReactNode }) {
  return (
    <div className="max-w-160 rounded-panel bg-surface p-4 shadow-card md:p-6">{children}</div>
  );
}

type NewProductField = 'sku' | 'name' | 'unitPrice' | 'currency';

export function NewProductForm({ onCreated }: { onCreated: (product: AdminProduct) => void }) {
  const { formRef, messageRef, problem, showFieldErrors, showFailure } =
    useFormErrors<NewProductField>();
  const creation = useSingleMutation({
    mutationFn: createProduct,
    onSuccess: onCreated,
    onError: (error) =>
      showFailure(
        error,
        {
          codes: {
            PRODUCT_SKU_ALREADY_EXISTS:
              'Bu ürün kodu kayıtlı. Başka bir kod girin; ürünü az önce gönderdiyseniz Tüm ürünler görünümünden kontrol edin.',
            // Everything else was checked before; which currencies exist is known by the server.
            VALIDATION_FAILED: 'Bu para birimi tanınmıyor. Üç harfli ISO kodunu girin, ör. TRY.',
          },
          unknownOutcome:
            'Ürünün oluşturulup oluşturulmadığı bilinmiyor. Yeniden göndermek güvenlidir: aynı ürün koduyla ikinci bir ürün oluşmaz.',
        },
        hasErrorCode(error, 'PRODUCT_SKU_ALREADY_EXISTS')
          ? 'sku'
          : hasErrorCode(error, 'VALIDATION_FAILED')
            ? 'currency'
            : undefined,
      ),
  });

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    const read = readForm(event);
    const [sku, name, description] = [read('sku'), read('name'), read('description')];
    const currency = read('currency').toUpperCase();
    const unitPrice = parseAmount(read('unitPrice'));
    const hasErrors = showFieldErrors(
      onlyErrors({
        sku: textError(sku, 'Ürün kodunu', MAX_SKU_LENGTH),
        name: textError(name, 'Ürün adını', MAX_NAME_LENGTH),
        unitPrice: unitPrice === undefined ? AMOUNT_ERROR : undefined,
        currency: /^[A-Z]{3}$/.test(currency) ? undefined : 'Üç harfli kodu girin, ör. TRY.',
      }),
    );
    if (!hasErrors && unitPrice !== undefined) {
      const product: NewProduct = { sku, name, unitPrice, currency };
      creation.submit(description === '' ? product : { ...product, description });
    }
  }

  return (
    <FormPanel>
      <form ref={formRef} noValidate onSubmit={handleSubmit} className="flex flex-col gap-5">
        <FormMessage problem={problem} messageRef={messageRef} />
        <TextField
          label="Ürün kodu (SKU)"
          name="sku"
          autoComplete="off"
          aria-required
          error={problem.fields.sku}
          hint="Her ürün için tektir ve sonradan değiştirilemez."
        />
        <NameField error={problem.fields.name} />
        <DescriptionField />
        <div className="grid grid-cols-1 gap-5 sm:grid-cols-[1fr_9rem]">
          <PriceField error={problem.fields.unitPrice} />
          <TextField
            label="Para birimi"
            name="currency"
            defaultValue="TRY"
            autoComplete="off"
            aria-required
            error={problem.fields.currency}
            hint="Sonradan değiştirilemez."
          />
        </div>
        <SubmitButton isPending={creation.isPending} label="Ürünü oluştur" pending="Oluşturuluyor…" />
      </form>
    </FormPanel>
  );
}

type ProductField = 'name' | 'unitPrice';

interface EditProductFormProps {
  product: KnownProduct;
  onSaved: (product: AdminProduct) => void;
}

/** Sends only what was changed, so that values the API did not tell are never overwritten. */
export function EditProductForm({ product, onSaved }: EditProductFormProps) {
  const { formRef, messageRef, problem, showFieldErrors, showMessage, showFailure } =
    useFormErrors<ProductField>();
  const update = useSingleMutation({
    mutationFn: (changes: ProductChanges) => updateProduct(product.id, changes),
    onSuccess: onSaved,
    onError: (error, changes) =>
      showFailure(
        error,
        {
          codes: {
            PRODUCT_NOT_FOUND: 'Bu ürün artık bulunamıyor.',
            ...(changes.unitPrice !== undefined && {
              VALIDATION_FAILED:
                'Fiyat, ürünün sona ermemiş bir kampanyadaki kampanya fiyatının altına inemez.',
            }),
          },
          unknownOutcome:
            'Değişikliklerin kaydedilip kaydedilmediği bilinmiyor. Yeniden göndermek güvenlidir: aynı değerler yazılır.',
        },
        changes.unitPrice !== undefined && hasErrorCode(error, 'VALIDATION_FAILED')
          ? 'unitPrice'
          : undefined,
      ),
  });
  const isPriceKnown = product.unitPrice !== undefined;
  const isDescriptionKnown = product.description !== undefined;

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    const read = readForm(event);
    const name = read('name');
    const priceText = read('unitPrice');
    const unitPrice = parseAmount(priceText);
    const isPriceLeft = priceText === '' && !isPriceKnown;
    const errors: FieldErrors<ProductField> = onlyErrors({
      name: textError(name, 'Ürün adını', MAX_NAME_LENGTH),
      unitPrice: unitPrice === undefined && !isPriceLeft ? AMOUNT_ERROR : undefined,
    });
    if (showFieldErrors(errors)) {
      return;
    }
    const changes = changedValues(product, {
      name,
      description: read('description'),
      unitPrice,
      status: read('status') as ProductStatus,
    });
    if (Object.keys(changes).length === 0) {
      showMessage('Değişiklik yok. Kaydetmek için bir alanı değiştirin.');
    } else {
      update.submit(changes);
    }
  }

  return (
    <FormPanel>
      <form ref={formRef} noValidate onSubmit={handleSubmit} className="flex flex-col gap-5">
        <FormMessage problem={problem} messageRef={messageRef} />
        <NameField defaultValue={product.name} error={problem.fields.name} />
        <DescriptionField
          defaultValue={product.description ?? ''}
          hint={
            isDescriptionKnown
              ? undefined
              : 'Kayıtlı açıklama gösterilemiyor. Boş bırakırsanız değişmez.'
          }
        />
        <div className="grid grid-cols-1 gap-5 sm:grid-cols-2">
          <PriceField
            defaultValue={product.unitPrice && formatAmount(product.unitPrice)}
            error={problem.fields.unitPrice}
            hint={
              isPriceKnown ? undefined : 'Kayıtlı fiyat gösterilemiyor. Boş bırakırsanız değişmez.'
            }
          />
          <SelectField
            label="Durum"
            name="status"
            defaultValue={product.status}
            hint="Yalnızca satıştaki ürünleri müşteriler görür."
          >
            {Object.entries(PRODUCT_STATUSES).map(([value, { label }]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </SelectField>
        </div>
        <SubmitButton
          isPending={update.isPending}
          label="Değişiklikleri kaydet"
          pending="Kaydediliyor…"
        />
      </form>
    </FormPanel>
  );
}

interface EditedValues {
  name: string;
  description: string;
  unitPrice: DecimalString | undefined;
  status: ProductStatus;
}

function changedValues(product: KnownProduct, edited: EditedValues): ProductChanges {
  const { name, description, unitPrice, status } = edited;
  return {
    ...(name !== product.name && { name }),
    ...(description !== (product.description ?? '') && { description }),
    ...(unitPrice !== undefined && unitPrice !== product.unitPrice && { unitPrice }),
    ...(status !== product.status && { status }),
  };
}

interface TextProps {
  defaultValue?: string | undefined;
  error?: string | undefined;
  hint?: string | undefined;
}

function NameField(props: TextProps) {
  return <TextField label="Ürün adı" name="name" autoComplete="off" aria-required {...props} />;
}

function DescriptionField(props: TextProps) {
  return <TextAreaField label="Açıklama" name="description" isOptional rows={4} {...props} />;
}

function PriceField({ hint = 'Örnek: 1.299,90', ...props }: TextProps) {
  return (
    <TextField
      label="Normal fiyat"
      name="unitPrice"
      inputMode="decimal"
      autoComplete="off"
      hint={hint}
      {...props}
    />
  );
}

interface SubmitButtonProps {
  variant?: 'primary' | 'secondary';
  isPending: boolean;
  label: string;
  pending: string;
}

export function SubmitButton({ variant, isPending, label, pending }: SubmitButtonProps) {
  return (
    <Button type="submit" variant={variant} aria-disabled={isPending} className="sm:self-start">
      {isPending ? pending : label}
    </Button>
  );
}
