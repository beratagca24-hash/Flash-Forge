import { useQuery, useQueryClient } from '@tanstack/react-query';
import { type ReactNode, useState } from 'react';

import { Button } from '../../../shared/components/Button';
import { PlusIcon } from '../../../shared/components/icons';
import { MessagePanel } from '../../../shared/components/MessagePanel';
import { QueryView } from '../../../shared/components/QueryView';
import { formatMoney } from '../../../shared/lib/money';
import { type CampaignOffer, campaignQuery } from '../../storefront/api/campaigns';
import { type AdminCampaign, invalidateCampaigns } from '../api/campaigns';
import { type Column, DataTable, TableSkeleton } from './DataTable';
import { SuccessNotice } from './forms';
import { type Offer, OfferDialog } from './OfferDialog';
import { ProductCell } from './ProductCell';

const COLUMNS: Column<Offer>[] = [
  {
    header: 'Ürün',
    cell: ({ product }) => <ProductCell name={product.name} sku={product.sku} />,
  },
  {
    header: 'Normal fiyat',
    cell: ({ product: { unitPrice, currency } }) => price(unitPrice, currency),
    isNumeric: true,
  },
  {
    header: 'Kampanya fiyatı',
    cell: ({ salePrice, product: { currency } }) => (
      <span className="font-semibold">{price(salePrice, currency)}</span>
    ),
    isNumeric: true,
  },
  {
    header: 'Müşteri sınırı',
    cell: ({ maxQuantityPerCustomer }) => maxQuantityPerCustomer ?? 'Yok',
    isNumeric: true,
  },
];

function price(amount: Offer['salePrice'] | undefined, currency = 'TRY'): string {
  return amount === undefined ? '–' : formatMoney({ amount, currency });
}

/** The products of a campaign. The API lists them only once the campaign is published. */
export function CampaignOffers({ campaign }: { campaign: AdminCampaign }) {
  const queryClient = useQueryClient();
  // Kept by this page only: what the server confirmed during this visit.
  const [savedOffers, setSavedOffers] = useState<Offer[]>([]);
  const [edited, setEdited] = useState<{ offer?: Offer } | null>(null);
  const [notice, setNotice] = useState<{ text: string; number: number } | null>(null);
  const isEnded = campaign.effectiveStatus === 'ENDED';
  const isDraft = campaign.status === 'DRAFT';
  const addButton = (
    <Button variant="secondary" onClick={() => setEdited({})}>
      <PlusIcon />
      Ürün ekle
    </Button>
  );

  function handleSaved(offer: Offer) {
    invalidateCampaigns(queryClient, campaign.id);
    setSavedOffers((offers) => [
      ...offers.filter(({ product }) => product.id !== offer.product.id),
      offer,
    ]);
    setEdited(null);
    setNotice((last) => ({
      text: `“${offer.product.name}” kaydedildi.`,
      number: (last?.number ?? 0) + 1,
    }));
  }

  const table = (offers: Offer[], empty: ReactNode) =>
    offers.length === 0 ? (
      empty
    ) : (
      <DataTable
        label="Kampanya ürünleri"
        columns={COLUMNS}
        rows={offers}
        rowKey={({ product }) => product.id}
        rowName={({ product }) => product.name}
        action={
          isEnded
            ? undefined
            : (offer) => (
                <Button
                  variant="secondary"
                  size="sm"
                  aria-label={`Değiştir: ${offer.product.name}`}
                  className="max-md:min-h-11 max-md:flex-1"
                  onClick={() => setEdited({ offer })}
                >
                  Değiştir
                </Button>
              )
        }
      />
    );

  return (
    <section aria-labelledby="offers-heading" className="mt-10">
      <div className="mb-8 flex flex-col items-start justify-between gap-x-6 gap-y-3 md:flex-row">
        <div>
          <h2 id="offers-heading" className="text-heading font-semibold tracking-tight">
            Kampanya ürünleri
          </h2>
          <p className="mt-1 max-w-prose leading-normal text-content-muted">
            {isDraft
              ? 'Sistem bir taslağın kayıtlı ürünlerini listelemez. Burada yalnızca bu ziyarette kaydettikleriniz görünür; önceden eklenenler kampanyada kalır ve yayınlanınca listelenir.'
              : 'Satışta olmayan ürünler bu listede görünmez.'}
          </p>
        </div>
        {/* Without a product, the button is in the message that takes the place of the table. */}
        {!isEnded && !(isDraft && savedOffers.length === 0) && (
          <div className="shrink-0">{addButton}</div>
        )}
      </div>
      {notice !== null && <SuccessNotice key={notice.number}>{notice.text}</SuccessNotice>}
      {isDraft ? (
        table(
          savedOffers,
          <MessagePanel title="Bu ziyarette ürün kaydedilmedi" headingLevel={2} actions={addButton}>
            <p>Yayınlamak için kampanyada en az bir ürün olmalı.</p>
          </MessagePanel>,
        )
      ) : (
        <PublishedOffers campaignId={campaign.id}>
          {(offers) =>
            table(
              offers,
              <MessagePanel title="Gösterilecek ürün yok" headingLevel={2}>
                <p>Kampanyadaki ürünler şu anda satışta değil.</p>
              </MessagePanel>,
            )
          }
        </PublishedOffers>
      )}
      {edited !== null && (
        <OfferDialog
          campaignId={campaign.id}
          offer={edited.offer}
          onClose={() => setEdited(null)}
          onSaved={handleSaved}
          onFailed={() => invalidateCampaigns(queryClient, campaign.id)}
        />
      )}
    </section>
  );
}

export function OffersSkeleton() {
  return <TableSkeleton rows={3} columns={COLUMNS} secondLine="text" hasAction />;
}

interface PublishedOffersProps {
  campaignId: string;
  children: (offers: Offer[]) => ReactNode;
}

function PublishedOffers({ campaignId, children }: PublishedOffersProps) {
  const query = useQuery(campaignQuery(campaignId));
  return (
    <QueryView
      query={query}
      loadingLabel="Kampanya ürünleri yükleniyor…"
      skeleton={<OffersSkeleton />}
      errorTitle="Kampanya ürünleri yüklenemedi"
      errorHeadingLevel={2}
    >
      {({ offers }) => children(offers.map(toOffer))}
    </QueryView>
  );
}

function toOffer({ productId, salePrice, maxQuantityPerCustomer, ...product }: CampaignOffer) {
  const { sku, name, unitPrice, currency } = product;
  const offer: Offer = {
    // The storefront's list holds products on sale only.
    product: { id: productId, sku, name, unitPrice, currency, status: 'ACTIVE' },
    salePrice,
    maxQuantityPerCustomer,
  };
  return offer;
}
