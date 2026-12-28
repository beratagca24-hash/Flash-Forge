import { useQuery } from '@tanstack/react-query';
import { useParams } from 'react-router';

import { hasErrorCode } from '../../../shared/api/errors';
import { Breadcrumb } from '../../../shared/components/Breadcrumb';
import { ButtonLink } from '../../../shared/components/Button';
import { MessagePanel } from '../../../shared/components/MessagePanel';
import { QueryView } from '../../../shared/components/QueryView';
import { Skeleton } from '../../../shared/components/Skeleton';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { isUuid } from '../../../shared/lib/uuid';
import { useOfferActions } from '../../checkout/components/useOfferActions';
import { type Campaign, campaignQuery } from '../api/campaigns';
import { CampaignHeader } from '../components/CampaignHeader';
import { CatalogGrid, CatalogSkeleton } from '../components/CatalogCard';
import { CAMPAIGNS, CampaignNotFound, InvalidLink } from '../components/missingPages';
import { OfferCard } from '../components/OfferCard';

const PRICE_NOTES: Record<Campaign['effectiveStatus'], string> = {
  SCHEDULED: 'Fiyatlar kampanya başladığında geçerli olacak.',
  ACTIVE: 'Fiyatlar kampanya süresince geçerlidir.',
  ENDED: 'Kampanya fiyatları artık geçerli değil.',
};

export function CampaignPage() {
  const { campaignId } = useParams();
  // The key: what was entered or sent for one campaign must not go on in another.
  return isUuid(campaignId) ? (
    <CampaignDetails key={campaignId} campaignId={campaignId} />
  ) : (
    <InvalidCampaignLink />
  );
}

function InvalidCampaignLink() {
  useDocumentTitle('Kampanya bağlantısı geçersiz');
  return <InvalidLink kind="campaign" />;
}

function CampaignDetails({ campaignId }: { campaignId: string }) {
  const query = useQuery(campaignQuery(campaignId));
  useDocumentTitle(query.data?.name ?? 'Kampanya');

  return (
    <>
      <Breadcrumb parent={CAMPAIGNS} current={query.data?.name} />
      <QueryView
        query={query}
        loadingLabel="Kampanya yükleniyor…"
        skeleton={<CampaignSkeleton />}
        errorTitle="Kampanya yüklenemedi"
        errorHeadingLevel={1}
        renderExpectedError={(error) =>
          hasErrorCode(error, 'CAMPAIGN_NOT_FOUND') ? <CampaignNotFound /> : null
        }
      >
        {(campaign) => (
          <>
            <CampaignHeader campaign={campaign} />
            <Offers campaign={campaign} />
          </>
        )}
      </QueryView>
    </>
  );
}

function Offers({ campaign }: { campaign: Campaign }) {
  const { offers, effectiveStatus } = campaign;
  const { notice, actionFor } = useOfferActions(campaign);
  if (offers.length === 0) {
    return (
      <div className="mt-8 md:mt-12">
        {notice}
        <MessagePanel
          title="Bu kampanyada gösterilecek ürün yok"
          headingLevel={2}
          actions={
            // The header of an ended campaign already has this link.
            effectiveStatus === 'ENDED' ? undefined : (
              <ButtonLink to="/">Aktif kampanyalara göz at</ButtonLink>
            )
          }
        >
          <p>Kampanyadaki ürünler şu anda satışta değil.</p>
        </MessagePanel>
      </div>
    );
  }
  return (
    <section aria-labelledby="offers-heading" className="mt-8 md:mt-12">
      <div className="mb-5 flex flex-wrap items-baseline justify-between gap-x-6 gap-y-1">
        <h2 id="offers-heading" className="text-heading font-semibold tracking-tight">
          Kampanya ürünleri{' '}
          <span className="font-normal text-content-muted">({offers.length})</span>
        </h2>
        <p className="text-body text-content-muted">{PRICE_NOTES[effectiveStatus]}</p>
      </div>
      {notice}
      <CatalogGrid>
        {offers.map((offer) => (
          <OfferCard
            key={offer.productId}
            offer={offer}
            campaignStatus={effectiveStatus}
            action={actionFor(offer)}
          />
        ))}
      </CatalogGrid>
    </section>
  );
}

/** Dark, because almost every campaign that is opened is active or will be; as high as usual. */
function CampaignSkeleton() {
  return (
    <>
      <div className="grid grid-cols-1 gap-7 rounded-panel bg-inverse p-5 shadow-card sm:p-8 md:grid-cols-[1fr_auto] md:items-center md:gap-8 lg:gap-10 lg:p-10">
        <div>
          <Skeleton isInverse className="h-6 w-20 rounded-pill" />
          <Skeleton isInverse className="mt-4 h-17 w-4/5 md:h-22 lg:h-11" />
          <Skeleton isInverse className="mt-5 h-10 w-full max-w-72" />
        </div>
        <div>
          <Skeleton isInverse className="h-4.5 w-40" />
          <Skeleton isInverse className="mt-3 h-20 w-full rounded-17 md:w-52 lg:w-64" />
        </div>
      </div>
      <div className="mt-8 md:mt-12">
        <div className="mb-5 flex flex-wrap items-center justify-between gap-x-6 gap-y-1">
          <Skeleton className="h-6.25 w-52" />
          <Skeleton className="h-4.5 w-60" />
        </div>
        <CatalogSkeleton cards={4} lines={3} hasAction />
      </div>
    </>
  );
}
