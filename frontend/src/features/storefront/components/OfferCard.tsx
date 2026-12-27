import type { ReactNode } from 'react';

import { PersonIcon } from '../../../shared/components/icons';
import type { Campaign, CampaignOffer } from '../api/campaigns';
import { CatalogCard } from './CatalogCard';
import { discountBadge, EndedOfferPrice, OfferPrice } from './offerPrice';

interface OfferCardProps {
  offer: CampaignOffer;
  campaignStatus: Campaign['effectiveStatus'];
  /** What the customer can do with the offer; shown below its conditions. */
  action?: ReactNode;
}

/** A product with its price and limit in a campaign; after the campaign the limit means nothing. */
export function OfferCard({ offer, campaignStatus, action }: OfferCardProps) {
  const { productId, sku, name, maxQuantityPerCustomer } = offer;
  const hasEnded = campaignStatus === 'ENDED';
  return (
    <CatalogCard
      product={{ id: productId, sku, name }}
      badge={hasEnded ? undefined : discountBadge(offer, 'solid')}
      action={action}
    >
      {hasEnded ? (
        <EndedOfferPrice offer={offer} />
      ) : (
        <>
          <OfferPrice offer={offer} />
          <p className="mt-2.5 flex items-center gap-1.5 text-body-sm text-content-muted">
            <PersonIcon className="size-4" />
            {maxQuantityPerCustomer === null
              ? 'Müşteri başına sınır yok'
              : `Müşteri başına en fazla ${maxQuantityPerCustomer} adet`}
          </p>
        </>
      )}
    </CatalogCard>
  );
}
