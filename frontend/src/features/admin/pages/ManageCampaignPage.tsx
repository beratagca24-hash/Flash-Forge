import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useParams } from 'react-router';

import { hasErrorCode } from '../../../shared/api/errors';
import { Breadcrumb } from '../../../shared/components/Breadcrumb';
import { Button } from '../../../shared/components/Button';
import { DateTime } from '../../../shared/components/DateTime';
import { PageHeading } from '../../../shared/components/PageHeading';
import { QueryView } from '../../../shared/components/QueryView';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { isUuid } from '../../../shared/lib/uuid';
import {
  type AdminCampaign,
  adminCampaignQuery,
  invalidateCampaigns,
  rememberCampaign,
} from '../api/campaigns';
import { CAMPAIGN_STATUSES } from '../api/statuses';
import { CampaignForm } from '../components/CampaignForm';
import { CampaignOffers } from '../components/CampaignOffers';
import { type CampaignStep, CampaignStepDialog } from '../components/CampaignStepDialog';
import { DetailList } from '../components/Details';
import { SuccessNotice } from '../components/forms';
import { CAMPAIGNS, InvalidRecordLink, RecordNotFound } from '../components/missingRecords';
import { FullId } from '../components/RecordId';
import { StatusBadge } from '../components/StatusBadge';
import { FormSkeleton } from './EditProductPage';

export function ManageCampaignPage() {
  const { campaignId } = useParams();
  return isUuid(campaignId) ? (
    <CampaignToManage key={campaignId} campaignId={campaignId} />
  ) : (
    <InvalidRecordLink kind="campaign" />
  );
}

function CampaignToManage({ campaignId }: { campaignId: string }) {
  const query = useQuery(adminCampaignQuery(campaignId));
  const { data } = query;
  const isFound = data !== undefined;
  useDocumentTitle(data?.name ?? 'Kampanya');

  useEffect(() => {
    if (isFound) {
      rememberCampaign(campaignId);
    }
  }, [campaignId, isFound]);

  return (
    <>
      <Breadcrumb parent={CAMPAIGNS} current={data?.name} />
      <div className="mt-8">
        <QueryView
          query={query}
          loadingLabel="Kampanya yükleniyor…"
          skeleton={<FormSkeleton fields={3} />}
          errorTitle="Kampanya yüklenemedi"
          errorHeadingLevel={1}
          renderExpectedError={(error) =>
            hasErrorCode(error, 'CAMPAIGN_NOT_FOUND') ? <RecordNotFound kind="campaign" /> : null
          }
        >
          {(campaign) => <Campaign campaign={campaign} />}
        </QueryView>
      </div>
    </>
  );
}

const DONE: Record<CampaignStep | 'save', string> = {
  publish: 'Kampanya yayınlandı.',
  end: 'Kampanya bitirildi.',
  save: 'Değişiklikler kaydedildi.',
};

function Campaign({ campaign }: { campaign: AdminCampaign }) {
  const queryClient = useQueryClient();
  const [step, setStep] = useState<CampaignStep | null>(null);
  const [done, setDone] = useState<{ what: keyof typeof DONE; number: number } | null>(null);
  const isDraft = campaign.status === 'DRAFT';

  function handleDone(what: keyof typeof DONE) {
    setStep(null);
    setDone((last) => ({ what, number: (last?.number ?? 0) + 1 }));
  }

  return (
    <>
      <PageHeading
        action={
          campaign.effectiveStatus === 'ENDED' ? undefined : (
            <div className="flex flex-wrap gap-element">
              <Button variant="secondary" onClick={() => setStep('end')}>
                Kampanyayı bitir
              </Button>
              {isDraft && <Button onClick={() => setStep('publish')}>Yayınla</Button>}
            </div>
          )
        }
      >
        {campaign.name}
      </PageHeading>
      {done !== null && <SuccessNotice key={done.number}>{DONE[done.what]}</SuccessNotice>}
      <div className="mb-6">
        <DetailList
          items={[
            {
              label: 'Durum',
              value: <StatusBadge look={CAMPAIGN_STATUSES[campaign.effectiveStatus]} />,
            },
            { label: 'Başlangıç', value: <DateTime instant={campaign.startsAt} /> },
            { label: 'Planlanan bitiş', value: <DateTime instant={campaign.endsAt} /> },
            { label: 'Kampanya kimliği', value: <FullId id={campaign.id} />, isWide: true },
          ]}
        />
      </div>
      {isDraft ? (
        <CampaignForm
          // The form starts with the saved values, so new ones need a new form.
          key={`${campaign.name}|${campaign.startsAt}|${campaign.endsAt}`}
          campaign={campaign}
          onSaved={() => {
            invalidateCampaigns(queryClient, campaign.id);
            handleDone('save');
          }}
          onFailed={() => invalidateCampaigns(queryClient, campaign.id)}
        />
      ) : (
        <p className="text-content-muted">
          Yayınlanan veya bitirilen kampanyanın adı ve tarihleri değiştirilemez.
        </p>
      )}
      <CampaignOffers campaign={campaign} />
      {step !== null && (
        <CampaignStepDialog
          campaign={campaign}
          step={step}
          onClose={() => setStep(null)}
          onDone={() => handleDone(step)}
        />
      )}
    </>
  );
}
