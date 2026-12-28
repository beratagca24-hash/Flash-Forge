import { useState } from 'react';

import { Button, ButtonLink } from '../../../shared/components/Button';
import { DateTime } from '../../../shared/components/DateTime';
import { PageHeading } from '../../../shared/components/PageHeading';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { listAddress } from '../api/adminList';
import { INVENTORY, type StockAdjustment, type StockRow } from '../api/products';
import { AdminList } from '../components/AdminList';
import type { Column } from '../components/DataTable';
import { Details } from '../components/Details';
import { SuccessNotice } from '../components/forms';
import { ProductCell } from '../components/ProductCell';
import { FullId } from '../components/RecordId';
import { StockDialog } from '../components/StockDialog';

const COLUMNS: Column<StockRow>[] = [
  {
    header: 'Ürün',
    cell: ({ name, sku, productStatus }) => (
      <ProductCell name={name} sku={sku} status={productStatus} />
    ),
  },
  {
    header: 'Eldeki',
    cell: ({ onHand }) => onHand,
    sortField: 'onHand',
    isNumeric: true,
    isSecondary: true,
  },
  {
    header: 'Ayrılan',
    cell: ({ reserved }) => reserved,
    sortField: 'reserved',
    isNumeric: true,
    isSecondary: true,
  },
  {
    header: 'Kullanılabilir',
    cell: ({ available }) => <span className="font-semibold">{available}</span>,
    sortField: 'available',
    isNumeric: true,
  },
  {
    header: 'Güncellenme',
    cell: ({ updatedAt }) => <DateTime instant={updatedAt} isShort />,
    sortField: 'updatedAt',
    isSecondary: true,
  },
];

interface Adjusted extends StockAdjustment {
  name: string;
  /** A new notice for every adjustment, so that it is announced and takes the focus again. */
  number: number;
}

export function InventoryPage() {
  useDocumentTitle('Stok');
  const [selected, setSelected] = useState<StockRow | null>(null);
  const [adjusted, setAdjusted] = useState<Adjusted | null>(null);

  function handleAdjusted(stock: StockRow, adjustment: StockAdjustment) {
    setSelected(null);
    setAdjusted((last) => ({ ...adjustment, name: stock.name, number: (last?.number ?? 0) + 1 }));
  }

  return (
    <>
      <PageHeading intro="Kullanılabilir adet, eldeki stoktan rezervasyonlara ayrılanlar düşülünce kalandır.">
        Stok
      </PageHeading>
      {adjusted !== null && (
        <SuccessNotice key={adjusted.number}>
          “{adjusted.name}” stoğu {Math.abs(adjusted.delta)} adet{' '}
          {adjusted.delta > 0 ? 'artırıldı' : 'azaltıldı'}. Eldeki: {adjusted.onHand}, ayrılan:{' '}
          {adjusted.reserved}, kullanılabilir: {adjusted.available}.
        </SuccessNotice>
      )}
      <AdminList
        definition={INVENTORY}
        noun="stok kaydı"
        title="Stok kayıtları"
        empty={{
          title: 'Henüz stok kaydı yok',
          text: 'Her yeni ürün için bir kayıt açılır.',
          action: (
            <ButtonLink to="/admin/products/new" variant="secondary">
              Ürün ekle
            </ButtonLink>
          ),
        }}
        columns={COLUMNS}
        secondLine="badge"
        rowKey={({ productId }) => productId}
        rowName={({ name }) => name}
        details={(stock) => <StockDetails stock={stock} />}
        action={(stock) => (
          <Button
            variant="secondary"
            size="sm"
            aria-label={`Stok düzelt: ${stock.name}`}
            className="whitespace-nowrap max-md:min-h-11"
            onClick={() => setSelected(stock)}
          >
            Stok düzelt
          </Button>
        )}
      />
      {selected !== null && (
        <StockDialog
          stock={selected}
          onClose={() => setSelected(null)}
          onAdjusted={(adjustment) => handleAdjusted(selected, adjustment)}
        />
      )}
    </>
  );
}

function StockDetails({ stock }: { stock: StockRow }) {
  const { productId, onHand, reserved, updatedAt } = stock;
  return (
    <Details
      items={[
        { label: 'Ürün kimliği', value: <FullId id={productId} />, isId: true },
        { label: 'Eldeki', value: onHand },
        { label: 'Ayrılan', value: reserved },
        { label: 'Güncellenme', value: <DateTime instant={updatedAt} /> },
      ]}
      links={[
        { to: listAddress('/admin/reservations', { productId }), label: 'Rezervasyonlar' },
        { to: listAddress('/admin/events', { aggregateId: productId }), label: 'Stok olayları' },
        { to: `/admin/products/${productId}`, label: 'Ürünü düzenle' },
      ]}
    />
  );
}
