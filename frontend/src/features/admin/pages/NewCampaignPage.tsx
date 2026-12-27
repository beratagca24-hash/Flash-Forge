import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';

import { getCurrentSession } from '../../../shared/api/sessionEvents';
import { Breadcrumb } from '../../../shared/components/Breadcrumb';
import { ButtonLink } from '../../../shared/components/Button';
import { PageHeading } from '../../../shared/components/PageHeading';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { type AdminCampaign, invalidateCampaigns, rememberCampaign } from '../api/campaigns';
import { CampaignForm } from '../components/CampaignForm';
import { CreatedPanel } from '../components/CreatedPanel';
import { CAMPAIGNS } from '../components/missingRecords';

export function NewCampaignPage() {
  useDocumentTitle('Yeni kampanya');
  const queryClient = useQueryClient();
  const [session] = useState(getCurrentSession);
  const [created, setCreated] = useState<AdminCampaign | null>(null);

  function handleSaved(campaign: AdminCampaign) {
    invalidateCampaigns(queryClient, campaign.id);
    // No list of the API shows a draft, so without this it could only be found by its ID. A late
    // answer must not end up in the storage of the next user.
    if (session === getCurrentSession()) {
      rememberCampaign(campaign.id);
    }
    setCreated(campaign);
  }

  return (
    <>
      <Breadcrumb parent={CAMPAIGNS} current="Yeni kampanya" />
      {created === null ? (
        <>
          <PageHeading intro="Kampanya taslak olarak açılır. Ürünleri ekleyip yayınlayana kadar müşteriler görmez.">
            Yeni kampanya
          </PageHeading>
          <CampaignForm onSaved={handleSaved} />
        </>
      ) : (
        <CreatedPanel
          title="Taslak oluşturuldu"
          actions={
            <ButtonLink to={`/admin/campaigns/${created.id}`}>Kampanyaya ürün ekle</ButtonLink>
          }
        >
          <p>“{created.name}” henüz yayında değil. Önce ürün ekleyin, sonra yayınlayın.</p>
        </CreatedPanel>
      )}
    </>
  );
}
