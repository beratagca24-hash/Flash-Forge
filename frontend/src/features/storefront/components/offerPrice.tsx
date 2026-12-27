import type { ReactNode } from 'react';

import { Badge } from '../../../shared/components/Badge';
import { Price } from '../../../shared/components/Price';
import { discountPercent, formatMoney } from '../../../shared/lib/money';
import type { CampaignOffer } from '../api/campaigns';

/**
 * The exact discount, or undefined when there is none worth a whole percent. Solid on a product
 * tile, soft on a white card.
 */
export function discountBadge(offer: CampaignOffer, tone: 'solid' | 'accent'): ReactNode {
  const percent = discountPercent(offer.unitPrice, offer.salePrice);
  return percent === null ? undefined : <Badge tone={tone}>%{percent} indirim</Badge>;
}

interface OfferPriceProps {
  offer: CampaignOffer;
  /** For narrow cards: the label of the regular price is for screen readers only. */
  isCompact?: boolean;
}

/** The campaign price first, then the regular price it replaces. */
export function OfferPrice({ offer, isCompact = false }: OfferPriceProps) {
  const { unitPrice, salePrice, currency } = offer;
  return (
    <>
      <p>
        <span className="sr-only">Kampanya fiyatı: </span>
        <Price value={{ amount: salePrice, currency }} />
      </p>
      {unitPrice !== salePrice && (
        <p className="mt-0.5 text-body text-content-muted tabular-nums">
          <span className={isCompact ? 'sr-only' : undefined}>Normal fiyat </span>
          <s>{formatMoney({ amount: unitPrice, currency })}</s>
        </p>
      )}
    </>
  );
}

/** Both prices in one line of a list. */
export function OfferPriceLine({ offer }: { offer: CampaignOffer }) {
  const { unitPrice, salePrice, currency } = offer;
  return (
    <p className="mt-1 flex flex-wrap items-baseline gap-x-2 text-body tabular-nums">
      <span className="font-semibold">
        <span className="sr-only">Kampanya fiyatı: </span>
        {formatMoney({ amount: salePrice, currency })}
      </span>
      {unitPrice !== salePrice && (
        <span className="text-body-sm text-content-muted">
          <span className="sr-only">Normal fiyat: </span>
          <s>{formatMoney({ amount: unitPrice, currency })}</s>
        </span>
      )}
    </p>
  );
}

/** After the campaign the regular price counts again. */
export function EndedOfferPrice({ offer }: { offer: CampaignOffer }) {
  const { unitPrice, salePrice, currency } = offer;
  return (
    <>
      <p>
        <span className="sr-only">Normal fiyat: </span>
        <Price value={{ amount: unitPrice, currency }} />
      </p>
      <p className="mt-0.5 text-body text-content-muted tabular-nums">
        Kampanyada {formatMoney({ amount: salePrice, currency })}
      </p>
    </>
  );
}
