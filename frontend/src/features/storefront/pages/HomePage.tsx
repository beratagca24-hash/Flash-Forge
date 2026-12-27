import { useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router';

import type { Page } from '../../../shared/api/types';
import { ButtonLink } from '../../../shared/components/Button';
import { ClockIcon } from '../../../shared/components/icons';
import { MessagePanel } from '../../../shared/components/MessagePanel';
import { PageHeading } from '../../../shared/components/PageHeading';
import { Pagination } from '../../../shared/components/Pagination';
import { QueryView } from '../../../shared/components/QueryView';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { useFocusOnChange } from '../../../shared/hooks/useFocusOnChange';
import { readPage } from '../../../shared/lib/pageAddress';
import { activeCampaignsQuery, type Campaign } from '../api/campaigns';
import { CampaignCard } from '../components/CampaignCard';
import { FeaturedCampaign } from '../components/FeaturedCampaign';
import { HomeSkeleton } from '../components/HomeSkeleton';

export function HomePage() {
  useDocumentTitle('Aktif kampanyalar');
  const [params] = useSearchParams();
  const page = readPage(params);
  const query = useQuery(activeCampaignsQuery(page));
  const headingRef = useFocusOnChange<HTMLHeadingElement>(page);
  // Also while loading, so that nothing moves when the campaigns arrive.
  const hasIntro = query.data ? query.data.items.length > 0 : !query.isError;

  return (
    <>
      <PageHeading
        ref={headingRef}
        intro={
          hasIntro
            ? 'Önce biten kampanya en üstte. Kampanya fiyatları süre dolana kadar geçerlidir.'
            : undefined
        }
      >
        Aktif kampanyalar
      </PageHeading>
      <QueryView
        query={query}
        loadingLabel="Kampanyalar yükleniyor…"
        skeleton={<HomeSkeleton hasFeatured={page === 0} />}
        errorTitle="Kampanyalar yüklenemedi"
        errorHeadingLevel={2}
      >
        {(campaigns) => <Campaigns campaigns={campaigns} />}
      </QueryView>
    </>
  );
}

function Campaigns({ campaigns }: { campaigns: Page<Campaign> }) {
  const { items, page, totalElements, totalPages } = campaigns;
  // The server puts the campaign that ends first at the top of the first page.
  const [featured, others] = page === 0 ? [items[0], items.slice(1)] : [undefined, items];

  if (totalElements === 0) {
    return (
      <MessagePanel
        title="Şu anda aktif kampanya yok"
        headingLevel={2}
        icon={<ClockIcon className="size-6" />}
        actions={<ButtonLink to="/products">Ürünlere göz at</ButtonLink>}
      >
        <p>Yeni bir kampanya başladığında burada görünür.</p>
      </MessagePanel>
    );
  }
  if (items.length === 0) {
    return (
      <MessagePanel
        title="Bu sayfada kampanya yok"
        headingLevel={2}
        icon={<ClockIcon className="size-6" />}
        actions={<ButtonLink to="/">İlk sayfaya git</ButtonLink>}
      >
        <p>Bazı kampanyalar bitmiş ve liste kısalmış olabilir.</p>
      </MessagePanel>
    );
  }
  return (
    <>
      <div className="flex flex-col gap-4 md:gap-5">
        {featured && <FeaturedCampaign campaign={featured} />}
        {others.length > 0 && (
          <ul className="grid grid-cols-1 gap-4 md:grid-cols-2 md:gap-5">
            {others.map((campaign) => (
              <CampaignCard key={campaign.id} campaign={campaign} />
            ))}
          </ul>
        )}
      </div>
      <Pagination page={page} totalPages={totalPages} />
    </>
  );
}
