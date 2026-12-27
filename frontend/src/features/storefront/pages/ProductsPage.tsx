import { useQuery } from '@tanstack/react-query';
import { type SubmitEvent, useEffect, useRef } from 'react';
import { useSearchParams } from 'react-router';

import type { Page } from '../../../shared/api/types';
import { ButtonLink, TextLink } from '../../../shared/components/Button';
import { SearchField, SelectField } from '../../../shared/components/fields';
import { SearchIcon } from '../../../shared/components/icons';
import { MessagePanel } from '../../../shared/components/MessagePanel';
import { PageHeading } from '../../../shared/components/PageHeading';
import { Pagination } from '../../../shared/components/Pagination';
import { Price } from '../../../shared/components/Price';
import { QueryView } from '../../../shared/components/QueryView';
import { Skeleton } from '../../../shared/components/Skeleton';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { useFocusOnChange } from '../../../shared/hooks/useFocusOnChange';
import {
  firstPageParams,
  MAX_SEARCH_LENGTH,
  PRODUCT_SORTS,
  type ProductListRequest,
  productsQuery,
  type ProductSummary,
  readProductList,
} from '../api/products';
import { CatalogCard, CatalogGrid, CatalogSkeleton } from '../components/CatalogCard';

export function ProductsPage() {
  const [params] = useSearchParams();
  const list = readProductList(params);
  const query = useQuery(productsQuery(list));
  const headingRef = useRef<HTMLHeadingElement>(null);
  useDocumentTitle(list.text === '' ? 'Ürünler' : `“${list.text}” araması`);

  return (
    <>
      <PageHeading ref={headingRef}>Ürünler</PageHeading>
      <ProductToolbar list={list} />
      <QueryView
        query={query}
        loadingLabel="Ürünler yükleniyor…"
        skeleton={
          <>
            <div className="mb-2 flex min-h-11 items-center">
              <Skeleton className="h-6 w-32" />
            </div>
            <CatalogSkeleton cards={8} lines={0} />
          </>
        }
        errorTitle="Ürünler yüklenemedi"
        errorHeadingLevel={2}
      >
        {(products) => (
          <Products
            products={products}
            list={list}
            // The link disappears together with the result of the search; the focus would be lost.
            onClearSearch={() => headingRef.current?.focus({ preventScroll: true })}
          />
        )}
      </QueryView>
    </>
  );
}

function ProductToolbar({ list }: { list: ProductListRequest }) {
  const [, setParams] = useSearchParams();
  const inputRef = useRef<HTMLInputElement>(null);

  // The address can change without the field: back, forward and "clear search".
  useEffect(() => {
    if (inputRef.current) {
      inputRef.current.value = list.text;
    }
  }, [list.text]);

  function show(change: Partial<ProductListRequest>) {
    setParams(firstPageParams({ ...list, ...change }), { preventScrollReset: true });
  }

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    show({ text: inputRef.current?.value.trim() ?? '' });
  }

  return (
    <div className="mb-8 flex flex-col gap-4 md:flex-row md:items-end md:gap-5">
      <form role="search" onSubmit={handleSubmit} className="md:flex-1">
        <SearchField
          ref={inputRef}
          name="q"
          label="Ürün ara"
          buttonLabel="Ara"
          placeholder="Ürün adı veya kodu"
          autoComplete="off"
          maxLength={MAX_SEARCH_LENGTH}
          defaultValue={list.text}
        />
      </form>
      <SelectField
        label="Sıralama"
        className="md:w-72"
        value={list.sort}
        onChange={({ target }) => {
          const sort = PRODUCT_SORTS.find(({ value }) => value === target.value);
          if (sort) {
            show({ sort: sort.value });
          }
        }}
      >
        {PRODUCT_SORTS.map(({ value, label }) => (
          <option key={value} value={value}>
            {label}
          </option>
        ))}
      </SelectField>
    </div>
  );
}

interface ProductsProps {
  products: Page<ProductSummary>;
  /** The request that the products answer, apart from the page and the order while they change. */
  list: ProductListRequest;
  onClearSearch: () => void;
}

function Products({ products, list, onClearSearch }: ProductsProps) {
  const { items, totalElements, totalPages, page } = products;
  const headingRef = useFocusOnChange<HTMLHeadingElement>(list.page);

  if (totalElements === 0) {
    return list.text === '' ? (
      <MessagePanel title="Henüz ürün yok" headingLevel={2}>
        <p>Ürünler eklendiğinde burada listelenir.</p>
      </MessagePanel>
    ) : (
      <MessagePanel
        title={`“${list.text}” için ürün bulunamadı`}
        headingLevel={2}
        icon={<SearchIcon className="size-6" />}
        actions={
          <ButtonLink
            to={{ search: firstPageParams({ ...list, text: '' }).toString() }}
            onClick={onClearSearch}
          >
            Aramayı temizle
          </ButtonLink>
        }
      >
        <p>Yazımı kontrol edin veya daha kısa bir sözcük deneyin.</p>
      </MessagePanel>
    );
  }
  if (items.length === 0) {
    return (
      <MessagePanel
        title="Bu sayfada ürün yok"
        headingLevel={2}
        actions={
          <ButtonLink to={{ search: firstPageParams(list).toString() }}>İlk sayfaya git</ButtonLink>
        }
      >
        <p>Liste bu sayfadan önce bitiyor.</p>
      </MessagePanel>
    );
  }
  return (
    <>
      <div className="mb-2 flex min-h-11 flex-wrap items-center justify-between gap-x-6">
        <h2
          ref={headingRef}
          tabIndex={-1}
          className="text-heading font-semibold tracking-tight wrap-anywhere outline-none"
        >
          {list.text === '' ? `${totalElements} ürün` : `“${list.text}” için ${totalElements} ürün`}
        </h2>
        {list.text !== '' && (
          <TextLink
            to={{ search: firstPageParams({ ...list, text: '' }).toString() }}
            onClick={onClearSearch}
            className="text-body"
          >
            Aramayı temizle
          </TextLink>
        )}
      </div>
      <CatalogGrid>
        {items.map((product) => (
          <CatalogCard key={product.id} product={product}>
            <p>
              <Price value={{ amount: product.unitPrice, currency: product.currency }} />
            </p>
          </CatalogCard>
        ))}
      </CatalogGrid>
      <Pagination page={page} totalPages={totalPages} />
    </>
  );
}
