import type { ReactNode } from 'react';

import { PersonIcon } from '../../../shared/components/icons';
import { MAX_QUANTITY } from '../../checkout/api/checkout';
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
  const { productId, sku, name, unitPrice, salePrice, maxQuantityPerCustomer } = offer;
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
          {/* In the grid, the line of the regular price and both lines of the limit are always there,
              so that the prices of a row stay level. */}
          {unitPrice === salePrice && (
            <div aria-hidden className="mt-0.5 text-body max-sm:hidden">
              &nbsp;
            </div>
          )}
          <div className="mt-2.5 text-body-sm text-content-muted sm:min-h-8.5">
            <p className="flex items-center gap-1.5">
              <PersonIcon className="size-4" />
              {maxQuantityPerCustomer === null
                ? 'Müşteri başına sınır yok'
                : `Müşteri başına en fazla ${maxQuantityPerCustomer} adet`}
            </p>
            {(maxQuantityPerCustomer ?? Infinity) > MAX_QUANTITY && (
              <p className="mt-0.5 pl-5.5">Tek seferde en fazla {MAX_QUANTITY} adet</p>
            )}
          </div>
        </>
      )}
    </CatalogCard>
  );
}
