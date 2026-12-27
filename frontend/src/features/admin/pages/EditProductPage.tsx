import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useParams } from 'react-router';

import { hasErrorCode } from '../../../shared/api/errors';
import { Breadcrumb } from '../../../shared/components/Breadcrumb';
import { TextLink } from '../../../shared/components/Button';
import { PageHeading } from '../../../shared/components/PageHeading';
import { QueryView } from '../../../shared/components/QueryView';
import { Skeleton } from '../../../shared/components/Skeleton';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { isUuid } from '../../../shared/lib/uuid';
import { listAddress } from '../api/adminList';
import {
  type AdminProduct,
  invalidateProducts,
  type KnownProduct,
  productToEditQuery,
} from '../api/products';
import { PRODUCT_STATUSES } from '../api/statuses';
import { DetailList } from '../components/Details';
import { SuccessNotice } from '../components/forms';
import { InvalidRecordLink, PRODUCTS, RecordNotFound } from '../components/missingRecords';
import { EditProductForm } from '../components/ProductForm';
import { FullId } from '../components/RecordId';
import { StatusBadge } from '../components/StatusBadge';

export function EditProductPage() {
  const { productId } = useParams();
  return isUuid(productId) ? (
    <ProductToEdit key={productId} productId={productId} />
  ) : (
    <InvalidRecordLink kind="product" />
  );
}

function ProductToEdit({ productId }: { productId: string }) {
  const query = useQuery(productToEditQuery(productId));
  useDocumentTitle(query.data?.name ?? 'Ürünü düzenle');

  return (
    <>
      <Breadcrumb parent={PRODUCTS} current={query.data?.name} />
      <div className="mt-8">
        <QueryView
          query={query}
          loadingLabel="Ürün yükleniyor…"
          skeleton={<FormSkeleton fields={4} />}
          errorTitle="Ürün yüklenemedi"
          errorHeadingLevel={1}
          renderExpectedError={(error) =>
            hasErrorCode(error, 'PRODUCT_NOT_FOUND') ? <RecordNotFound kind="product" /> : null
          }
        >
          {(product) => <Editor loaded={product} />}
        </QueryView>
      </div>
    </>
  );
}

function Editor({ loaded }: { loaded: KnownProduct }) {
  const queryClient = useQueryClient();
  // The answer to a change holds every value, also those the API does not tell otherwise.
  const [saved, setSaved] = useState<{ product: AdminProduct; number: number } | null>(null);
  const product = saved?.product ?? loaded;
  const { id, sku, name, status, currency } = product;

  function handleSaved(changed: AdminProduct) {
    invalidateProducts(queryClient);
    setSaved((last) => ({ product: changed, number: (last?.number ?? 0) + 1 }));
  }

  return (
    <>
      <PageHeading>{name}</PageHeading>
      {saved !== null && (
        <div className="max-w-160">
          <SuccessNotice key={saved.number}>Değişiklikler kaydedildi.</SuccessNotice>
        </div>
      )}
      <div className="mb-6 max-w-160">
        <DetailList
          items={[
            { label: 'Durum', value: <StatusBadge look={PRODUCT_STATUSES[status]} /> },
            { label: 'Ürün kodu', value: sku },
            { label: 'Para birimi', value: currency },
            { label: 'Ürün kimliği', value: <FullId id={id} />, isWide: true },
          ]}
        />
        <TextLink to={listAddress('/admin/inventory', { productId: id })}>Ürünün stoğu</TextLink>
      </div>
      <EditProductForm key={saved?.number ?? 0} product={product} onSaved={handleSaved} />
    </>
  );
}

export function FormSkeleton({ fields }: { fields: number }) {
  return (
    <>
      <Skeleton className="h-6 w-64 max-w-full" />
      <Skeleton className="mt-8 h-24 max-w-160" />
      <div className="mt-6 flex max-w-160 flex-col gap-5 rounded-panel bg-surface p-4 shadow-card md:p-6">
        {Array.from({ length: fields }, (_, field) => (
          <div key={field}>
            <Skeleton className="h-4 w-24" />
            <Skeleton className="mt-1.5 h-11" />
          </div>
        ))}
        <Skeleton className="h-11 w-44" />
      </div>
    </>
  );
}
