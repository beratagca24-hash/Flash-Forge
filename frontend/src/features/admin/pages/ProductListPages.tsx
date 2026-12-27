import { NavLink } from 'react-router';

import { ButtonLink } from '../../../shared/components/Button';
import { DateTime } from '../../../shared/components/DateTime';
import { PlusIcon } from '../../../shared/components/icons';
import { PageHeading } from '../../../shared/components/PageHeading';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { formatMoney } from '../../../shared/lib/money';
import {
  ALL_PRODUCTS,
  type ProductOnSale,
  PRODUCTS_ON_SALE,
  type StockRow,
} from '../api/products';
import { AdminList } from '../components/AdminList';
import type { Column } from '../components/DataTable';
import { ProductCell } from '../components/ProductCell';

/** The API has no product list for administrators, so there are two views (AdminScreens.md §4). */
const VIEWS = [
  { to: '/admin/products', label: 'Satıştaki ürünler' },
  { to: '/admin/products/all', label: 'Tüm ürünler' },
];

function ProductsHeading({ intro }: { intro: string }) {
  return (
    <>
      <PageHeading intro={intro} action={<NewProductLink />}>
        Ürünler
      </PageHeading>
      <nav aria-label="Ürün görünümleri" className="mb-6 border-b border-line">
        <ul className="flex gap-2">
          {VIEWS.map(({ to, label }) => (
            <li key={to}>
              <NavLink
                to={to}
                end
                className="-mb-px inline-flex min-h-11 items-center border-b-2 border-transparent px-3 text-content-muted -outline-offset-2 hover:text-content aria-[current=page]:border-accent aria-[current=page]:font-semibold aria-[current=page]:text-accent"
              >
                {label}
              </NavLink>
            </li>
          ))}
        </ul>
      </nav>
    </>
  );
}

function NewProductLink() {
  return (
    <ButtonLink to="/admin/products/new">
      <PlusIcon />
      Ürün ekle
    </ButtonLink>
  );
}

function EditLink({ id, name }: { id: string; name: string }) {
  return (
    <ButtonLink
      to={`/admin/products/${id}`}
      variant="secondary"
      size="sm"
      aria-label={`Düzenle: ${name}`}
      className="max-md:min-h-11 max-md:flex-1"
    >
      Düzenle
    </ButtonLink>
  );
}

const ON_SALE_COLUMNS: Column<ProductOnSale>[] = [
  { header: 'Ürün', cell: (product) => <ProductCell name={product.name} sku={product.sku} />, sortField: 'name' },
  {
    header: 'Normal fiyat',
    cell: ({ unitPrice, currency }) => formatMoney({ amount: unitPrice, currency }),
    sortField: 'unitPrice',
    isNumeric: true,
  },
];

export function ProductsOnSalePage() {
  useDocumentTitle('Satıştaki ürünler');
  return (
    <>
      <ProductsHeading intro="Müşterilerin gördüğü ürünler, fiyatlarıyla." />
      <AdminList
        definition={PRODUCTS_ON_SALE}
        noun="ürün"
        title="Satıştaki ürünler"
        empty={{
          title: 'Satışta ürün yok',
          text: 'Yeni bir ürün ekleyin veya Tüm ürünler görünümünden birini satışa açın.',
          action: (
            <ButtonLink to="/admin/products/all" variant="secondary">
              Tüm ürünleri göster
            </ButtonLink>
          ),
        }}
        columns={ON_SALE_COLUMNS}
        secondLine="text"
        rowKey={({ id }) => id}
        rowName={({ name }) => name}
        action={({ id, name }) => <EditLink id={id} name={name} />}
      />
    </>
  );
}

const ALL_COLUMNS: Column<StockRow>[] = [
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
    cell: ({ available }) => available,
    sortField: 'available',
    isNumeric: true,
  },
  {
    header: 'Stok güncellemesi',
    cell: ({ updatedAt }) => <DateTime instant={updatedAt} isShort />,
    sortField: 'updatedAt',
  },
];

export function AllProductsPage() {
  useDocumentTitle('Tüm ürünler');
  return (
    <>
      <ProductsHeading intro="Satışta olmayan ve arşivlenen ürünler dahil. Bu görünüm stok listesinden gelir: fiyat içermez ve ada göre aranamaz." />
      <AdminList
        definition={ALL_PRODUCTS}
        noun="ürün"
        title="Tüm ürünler"
        empty={{
          title: 'Henüz ürün yok',
          text: 'Eklenen her ürün burada listelenir.',
          action: (
            <ButtonLink to="/admin/products/new" variant="secondary">
              İlk ürünü ekle
            </ButtonLink>
          ),
        }}
        columns={ALL_COLUMNS}
        secondLine="badge"
        rowKey={({ productId }) => productId}
        rowName={({ name }) => name}
        action={({ productId, name }) => <EditLink id={productId} name={name} />}
      />
    </>
  );
}
