import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';

import { Breadcrumb } from '../../../shared/components/Breadcrumb';
import { Button, ButtonLink } from '../../../shared/components/Button';
import { PageHeading } from '../../../shared/components/PageHeading';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { listAddress } from '../api/adminList';
import { type AdminProduct, invalidateProducts } from '../api/products';
import { CreatedPanel } from '../components/CreatedPanel';
import { PRODUCTS } from '../components/missingRecords';
import { NewProductForm } from '../components/ProductForm';

export function NewProductPage() {
  useDocumentTitle('Yeni ürün');
  const queryClient = useQueryClient();
  const [created, setCreated] = useState<AdminProduct | null>(null);

  function handleCreated(product: AdminProduct) {
    invalidateProducts(queryClient);
    setCreated(product);
  }

  return (
    <>
      <Breadcrumb parent={PRODUCTS} current="Yeni ürün" />
      {created === null ? (
        <>
          <PageHeading intro="Ürün satışta olarak ve stoksuz açılır.">Yeni ürün</PageHeading>
          <NewProductForm onCreated={handleCreated} />
        </>
      ) : (
        <CreatedPanel
          title="Ürün oluşturuldu"
          actions={
            <>
              <ButtonLink to={listAddress('/admin/inventory', { productId: created.id })}>
                Stok ekle
              </ButtonLink>
              <ButtonLink to={`/admin/products/${created.id}`} variant="secondary">
                Ürünü düzenle
              </ButtonLink>
              <Button variant="secondary" onClick={() => setCreated(null)}>
                Yeni ürün ekle
              </Button>
            </>
          }
        >
          <p>
            “{created.name}” ({created.sku}) satışta, ama stoğu 0. Rezervasyon için stok ekleyin.
          </p>
        </CreatedPanel>
      )}
    </>
  );
}
