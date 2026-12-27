import { useQuery } from '@tanstack/react-query';
import { useParams } from 'react-router';

import { hasErrorCode } from '../../../shared/api/errors';
import { Breadcrumb } from '../../../shared/components/Breadcrumb';
import { TextLink } from '../../../shared/components/Button';
import { TagIcon } from '../../../shared/components/icons';
import { Price } from '../../../shared/components/Price';
import { QueryView } from '../../../shared/components/QueryView';
import { Skeleton } from '../../../shared/components/Skeleton';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { isUuid } from '../../../shared/lib/uuid';
import { type Product, productQuery } from '../api/products';
import { InvalidLink, ProductNotFound, PRODUCTS } from '../components/missingPages';
import { ProductTile } from '../components/ProductTile';

/**
 * From md on two columns: the tile, exactly as high as name and price, and below it the heading of
 * the description beside its text. So no corner stays empty and the tile is never the largest part.
 */
const LAYOUT =
  'grid grid-cols-1 gap-x-10 rounded-panel bg-surface p-3 pb-8 shadow-card md:grid-cols-[2fr_3fr] lg:grid-cols-[1fr_2fr]';
const TILE = 'aspect-[3/2] w-full rounded-20 md:aspect-auto md:h-full';
const FACTS = 'px-3 pt-6 md:pt-5 md:pr-8 md:pl-0';
const DESCRIPTION =
  'mx-3 mt-6 border-t border-line pt-6 md:col-span-2 md:grid md:grid-cols-subgrid md:items-baseline md:mr-8 md:ml-5';

export function ProductPage() {
  const { productId } = useParams();
  return isUuid(productId) ? <ProductDetails productId={productId} /> : <InvalidProductLink />;
}

function InvalidProductLink() {
  useDocumentTitle('Ürün bağlantısı geçersiz');
  return <InvalidLink kind="product" />;
}

function ProductDetails({ productId }: { productId: string }) {
  const query = useQuery(productQuery(productId));
  useDocumentTitle(query.data?.name ?? 'Ürün');

  return (
    <>
      <Breadcrumb parent={PRODUCTS} current={query.data?.name} />
      <QueryView
        query={query}
        loadingLabel="Ürün yükleniyor…"
        skeleton={<ProductSkeleton />}
        errorTitle="Ürün yüklenemedi"
        errorHeadingLevel={1}
        renderExpectedError={(error) =>
          hasErrorCode(error, 'PRODUCT_NOT_FOUND') ? <ProductNotFound /> : null
        }
      >
        {(product) => <ProductView product={product} />}
      </QueryView>
    </>
  );
}

function ProductView({ product }: { product: Product }) {
  const { name, sku, unitPrice, currency, description } = product;
  return (
    <article className={LAYOUT}>
      <ProductTile name={name} size="lg" className={TILE} label="Ürün görseli yok" />
      <div className={FACTS}>
        <h1 className="text-title font-semibold tracking-tight text-balance wrap-anywhere">
          {name}
        </h1>
        <p className="mt-2 text-body text-content-muted wrap-anywhere">Ürün kodu: {sku}</p>
        <p className="mt-6 text-body text-content-muted">Normal fiyat</p>
        <p className="mt-1">
          <Price value={{ amount: unitPrice, currency }} size="page" />
        </p>
        <div className="mt-4 flex items-start gap-2 text-body leading-normal text-content-muted">
          <TagIcon className="mt-0.5 size-5 text-accent" />
          <div>
            <p>Kampanya fiyatları kampanya sayfalarında gösterilir.</p>
            <TextLink to="/">Aktif kampanyalara göz at</TextLink>
          </div>
        </div>
      </div>
      <div className={DESCRIPTION}>
        <h2 className="text-heading font-semibold tracking-tight">Açıklama</h2>
        {description === null ? (
          <p className="mt-3 text-content-muted md:mt-0">Bu ürün için açıklama eklenmemiş.</p>
        ) : (
          <p className="mt-3 max-w-prose leading-relaxed md:mt-0 wrap-anywhere whitespace-pre-line">
            {description}
          </p>
        )}
      </div>
    </article>
  );
}

function ProductSkeleton() {
  return (
    <div className={LAYOUT}>
      <Skeleton className={TILE} />
      <div className={FACTS}>
        <Skeleton className="h-8 w-4/5" />
        <Skeleton className="mt-3 h-4 w-2/5" />
        <Skeleton className="mt-7 h-4 w-1/4" />
        <Skeleton className="mt-3 h-8 w-1/2" />
        <Skeleton className="mt-4 h-14 w-full" />
      </div>
      <div className={DESCRIPTION}>
        <Skeleton className="h-6 w-32" />
        <div className="mt-4 flex flex-col gap-3 md:mt-1">
          <Skeleton className="h-4 w-full" />
          <Skeleton className="h-4 w-full" />
          <Skeleton className="h-4 w-3/5" />
        </div>
      </div>
    </div>
  );
}
