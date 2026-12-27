import { Link } from 'react-router';

import { CountdownLine } from '../../../shared/components/Countdown';
import { ArrowRightIcon } from '../../../shared/components/icons';
import type { Campaign, CampaignOffer } from '../api/campaigns';
import { discountBadge, OfferPriceLine } from './offerPrice';
import { ProductTile } from './ProductTile';

const MAX_OFFERS = 3;

/** An active campaign in the list. The whole card is one link to the campaign. */
export function CampaignCard({ campaign }: { campaign: Campaign }) {
  const { id, name, endsAt, offers } = campaign;
  return (
    <li className="group relative flex flex-col rounded-panel bg-surface p-5 shadow-card transition-shadow hover:shadow-floating has-[a:focus-visible]:outline-2 has-[a:focus-visible]:outline-offset-2 has-[a:focus-visible]:outline-accent motion-reduce:transition-none md:p-6">
      <h2 className="text-heading font-semibold tracking-tight text-pretty wrap-anywhere">
        <Link
          to={`/campaigns/${id}`}
          className="outline-none after:absolute after:inset-0 after:rounded-panel"
        >
          {name}
        </Link>
      </h2>
      <div className="mt-2">
        <CountdownLine label="Bitmesine" until={endsAt} />
      </div>
      {offers.length > 0 ? (
        <ul className="mt-5 flex flex-col gap-element">
          {offers.slice(0, MAX_OFFERS).map((offer) => (
            <OfferRow key={offer.productId} offer={offer} />
          ))}
        </ul>
      ) : (
        <p className="mt-5 text-content-muted">Bu kampanyada gösterilecek ürün yok.</p>
      )}
      <p className="mt-auto flex items-center justify-between gap-element pt-5 text-body">
        <span className="text-content-muted">{offers.length} ürün</span>
        <span
          aria-hidden="true"
          className="inline-flex items-center gap-1.5 font-semibold text-accent group-hover:text-accent-hover"
        >
          Kampanyayı incele
          <ArrowRightIcon className="size-4" />
        </span>
      </p>
    </li>
  );
}

/** On a phone the third one is left out: the page would become very long. */
function OfferRow({ offer }: { offer: CampaignOffer }) {
  return (
    <li className="flex items-center gap-element max-md:nth-3:hidden">
      <ProductTile name={offer.name} size="sm" className="size-14 rounded-17" />
      <div className="min-w-0 flex-1">
        {/* The badge shares the line of the name, so that the prices have the full width. */}
        <div className="flex items-start justify-between gap-2">
          <p className="mt-0.5 line-clamp-2 text-body leading-snug wrap-anywhere">{offer.name}</p>
          {discountBadge(offer, 'accent')}
        </div>
        <OfferPriceLine offer={offer} />
      </div>
    </li>
  );
}
