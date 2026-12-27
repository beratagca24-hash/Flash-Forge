import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { useParams } from 'react-router';

import { hasErrorCode } from '../../../shared/api/errors';
import { Breadcrumb } from '../../../shared/components/Breadcrumb';
import { Button } from '../../../shared/components/Button';
import { DateTime } from '../../../shared/components/DateTime';
import { ErrorMessage } from '../../../shared/components/ErrorText';
import { PageHeading } from '../../../shared/components/PageHeading';
import { QueryView } from '../../../shared/components/QueryView';
import { Skeleton } from '../../../shared/components/Skeleton';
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
import { FactsPanel } from '../components/Details';
import { MESSAGE_BOX, SuccessNotice } from '../components/forms';
import { CAMPAIGNS, InvalidRecordLink, RecordNotFound } from '../components/missingRecords';
import { FullId } from '../components/RecordId';
import { StatusBadge } from '../components/StatusBadge';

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
          skeleton={<CampaignSkeleton />}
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

  // The form starts with the saved values, so new ones need a new form; undoing the edits as well.
  const [undone, setUndone] = useState(0);
  const formKey = [campaign.name, campaign.startsAt, campaign.endsAt, undone].join('|');
  const [editedForm, setEditedForm] = useState<string | null>(null);
  const isEdited = editedForm === formKey;
  const [isPublishBlocked, setIsPublishBlocked] = useState(false);

  function handleEdit(isDifferent: boolean) {
    setEditedForm(isDifferent ? formKey : null);
    setIsPublishBlocked(false);
  }

  /** The server publishes what is saved, and nothing of it can be changed afterwards. */
  function handlePublish() {
    if (isEdited) {
      setIsPublishBlocked(true);
    } else {
      setStep('publish');
    }
  }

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
              {isDraft && <Button onClick={handlePublish}>Yayınla</Button>}
            </div>
          )
        }
      >
        {campaign.name}
      </PageHeading>
      {done !== null && (
        <div className="max-w-160">
          <SuccessNotice key={done.number}>{DONE[done.what]}</SuccessNotice>
        </div>
      )}
      {isEdited && isPublishBlocked && (
        <UnsavedNotice
          onUndo={() => {
            setUndone(undone + 1);
            handleEdit(false);
          }}
        />
      )}
      <FactsPanel
        items={[
          {
            label: 'Durum',
            value: <StatusBadge look={CAMPAIGN_STATUSES[campaign.effectiveStatus]} />,
          },
          // The form of a draft shows its times.
          {
            label: 'Başlangıç',
            value: isDraft ? null : <DateTime instant={campaign.startsAt} />,
          },
          {
            label: 'Planlanan bitiş',
            value: isDraft ? null : <DateTime instant={campaign.endsAt} />,
          },
          { label: 'Kampanya kimliği', value: <FullId id={campaign.id} />, isWide: true },
        ]}
      />
      {isDraft ? (
        <CampaignForm
          key={formKey}
          campaign={campaign}
          onEdit={handleEdit}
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

/** Publishing was asked for while the form holds something else than the server. */
function UnsavedNotice({ onUndo }: { onUndo: () => void }) {
  const noticeRef = useRef<HTMLDivElement>(null);
  useEffect(() => noticeRef.current?.focus(), []);
  return (
    <div
      ref={noticeRef}
      role="alert"
      tabIndex={-1}
      className={`${MESSAGE_BOX} mb-6 flex max-w-160 flex-col items-start gap-3`}
    >
      <ErrorMessage>
        Kampanya yayınlanmadı: kaydedilmemiş değişiklikler var. Yayınlanan ad ve tarihler sonradan
        değiştirilemez; önce değişiklikleri kaydedin veya geri alın.
      </ErrorMessage>
      <Button variant="secondary" size="sm" className="max-md:min-h-11" onClick={onUndo}>
        Değişiklikleri geri al
      </Button>
    </div>
  );
}

/** What every campaign has, in whatever state: its name, its facts and its products. */
function CampaignSkeleton() {
  return (
    <>
      <Skeleton className="h-6 w-64 max-w-full" />
      <div className="mt-8 flex max-w-160 flex-col gap-4 rounded-panel bg-surface p-4 shadow-card md:p-6">
        <Skeleton className="h-9 w-32" />
        <Skeleton className="h-9 w-80 max-w-full" />
      </div>
      <Skeleton className="mt-10 h-5 w-40" />
      <Skeleton className="mt-3 h-4 max-w-prose" />
      <div className="mt-8 h-48 rounded-panel bg-surface shadow-card" />
    </>
  );
}
