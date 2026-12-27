import { useId } from 'react';

import { Badge } from '../../../shared/components/Badge';
import { ButtonLink } from '../../../shared/components/Button';
import { CountdownPanel } from '../../../shared/components/Countdown';
import { DateTime } from '../../../shared/components/DateTime';
import { ArrowRightIcon, ClockIcon } from '../../../shared/components/icons';
import type { Campaign, CampaignOffer } from '../api/campaigns';
import { discountBadge, OfferPrice } from './offerPrice';
import { ProductTile } from './ProductTile';

const MAX_OFFERS = 3;

/**
 * The campaign that ends first, with its countdown and up to three of its products. The whole panel
 * is one link to the campaign, like the cards below it.
 */
export function FeaturedCampaign({ campaign }: { campaign: Campaign }) {
  const headingId = useId();
  const { id, name, endsAt, offers } = campaign;
  return (
    <section
      aria-labelledby={headingId}
      className="relative grid grid-cols-1 gap-8 rounded-panel bg-inverse p-5 text-on-inverse shadow-card transition-shadow hover:shadow-floating motion-reduce:transition-none sm:p-8 lg:grid-cols-2 lg:items-center lg:gap-10 lg:p-10"
    >
      <div>
        <Badge tone="inverse">
          <ClockIcon className="size-4" />
          İlk bitecek
        </Badge>
        <h2
          id={headingId}
          className="mt-4 text-title font-semibold tracking-tight text-balance wrap-anywhere md:text-display"
        >
          {name}
        </h2>
        <div className="mt-6">
          <CountdownPanel
            label="Kampanyanın bitmesine"
            until={endsAt}
            overLabel="Kampanya süresi doldu"
          />
        </div>
        <p className="mt-4 text-body text-on-inverse-accent">
          Bitiş: <DateTime instant={endsAt} />
        </p>
        <ButtonLink
          to={`/campaigns/${id}`}
          variant="inverse"
          className="mt-7 w-full after:absolute after:inset-0 after:rounded-panel sm:w-auto"
        >
          <span className="sr-only">{name}:</span> Kampanyayı incele
          <ArrowRightIcon />
        </ButtonLink>
      </div>
      {offers.length > 0 && (
        <div>
          <ul className="grid grid-cols-1 gap-element sm:grid-cols-3">
            {offers.slice(0, MAX_OFFERS).map((offer) => (
              <FeaturedOffer key={offer.productId} offer={offer} />
            ))}
          </ul>
          <p className="mt-4 text-center text-body text-on-inverse-accent sm:text-right">
            Kampanyada {offers.length} ürün
          </p>
        </div>
      )}
    </section>
  );
}

/** On a phone the third one is left out: the page would become very long. */
function FeaturedOffer({ offer }: { offer: CampaignOffer }) {
  return (
    <li className="flex rounded-20 bg-surface p-2 text-content max-sm:nth-3:hidden sm:flex-col">
      <ProductTile
        name={offer.name}
        size="sm"
        // On a phone the tile is low: the initials move down, clear of the badge.
        className="w-26 rounded-17 max-sm:pt-8 sm:h-30 sm:w-full"
        badge={discountBadge(offer, 'solid')}
      />
      <div className="flex min-w-0 flex-1 flex-col px-3 py-2 sm:px-1.5 sm:pt-3 sm:pb-1.5">
        <p className="line-clamp-3 text-body leading-snug font-semibold text-pretty wrap-anywhere">
          {offer.name}
        </p>
        <div className="mt-auto pt-2">
          <OfferPrice offer={offer} isCompact />
        </div>
      </div>
    </li>
  );
}
