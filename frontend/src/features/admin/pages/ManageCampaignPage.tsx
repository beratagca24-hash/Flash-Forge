import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { useLocation, useParams } from 'react-router';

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
} from '../api/campaigns';
import { CAMPAIGN_STATUSES } from '../api/statuses';
import { CampaignForm } from '../components/CampaignForm';
import { CampaignOffers, OffersSkeleton } from '../components/CampaignOffers';
import { type CampaignStep, CampaignStepDialog } from '../components/CampaignStepDialog';
import { FactsPanel } from '../components/Details';
import { FieldSkeleton } from '../components/FieldSkeleton';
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
  // The list knows it; without it, a published campaign is more likely. A reload after publishing still says
  // draft: that changes only the skeleton.
  const { isDraft } = (useLocation().state ?? {}) as { isDraft?: boolean };
  useDocumentTitle(data?.name ?? 'Kampanya');

  return (
    <>
      <Breadcrumb parent={CAMPAIGNS} current={data?.name} />
      <QueryView
        query={query}
        loadingLabel="Kampanya yükleniyor…"
        skeleton={<CampaignSkeleton isDraft={isDraft === true} />}
        errorTitle="Kampanya yüklenemedi"
        errorHeadingLevel={1}
        renderExpectedError={(error) =>
          hasErrorCode(error, 'CAMPAIGN_NOT_FOUND') ? <RecordNotFound kind="campaign" /> : null
        }
      >
        {(campaign) => <Campaign campaign={campaign} />}
      </QueryView>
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

/** A draft has a second button, a form in place of its times, and no list of products yet. */
function CampaignSkeleton({ isDraft }: { isDraft: boolean }) {
  const facts = isDraft
    ? ['Durum', 'Kampanya kimliği']
    : ['Durum', 'Başlangıç', 'Planlanan bitiş', 'Kampanya kimliği'];
  return (
    <>
      <div className="mb-8 flex flex-col items-start justify-between gap-x-6 gap-y-4 md:flex-row">
        <Skeleton className="h-6 w-64 max-w-full" />
        <div className="flex gap-element">
          <Skeleton className="h-11 w-37" />
          {isDraft && <Skeleton className="h-11 w-24" />}
        </div>
      </div>
      <FactsPanel
        items={facts.map((label) => ({
          label,
          value: <Skeleton className="h-5 w-4/5" />,
          isWide: label === 'Kampanya kimliği',
        }))}
      />
      {isDraft ? (
        <div className="flex max-w-160 flex-col gap-5 rounded-panel bg-surface p-4 shadow-card md:p-6">
          <FieldSkeleton />
          <div className="grid grid-cols-1 gap-5 sm:grid-cols-2">
            <FieldSkeleton />
            <FieldSkeleton />
          </div>
          <Skeleton className="h-4 w-4/5" />
          <Skeleton className="h-11 w-44 max-sm:w-full" />
        </div>
      ) : (
        <Skeleton className="h-5 max-w-120" />
      )}
      <div className="mt-10 mb-8 flex flex-col items-start justify-between gap-x-6 gap-y-3 md:flex-row">
        <div className="w-full max-w-prose">
          <Skeleton className="h-5 w-40" />
          <Skeleton className={`mt-1 max-w-full ${isDraft ? 'h-16 max-sm:h-21' : 'h-5 w-72'}`} />
        </div>
        {!isDraft && <Skeleton className="h-11 w-33 shrink-0" />}
      </div>
      {isDraft ? (
        <div className="flex flex-col items-center rounded-panel bg-surface px-6 py-10 shadow-card md:py-14">
          <Skeleton className="size-14 rounded-pill" />
          <Skeleton className="mt-5 h-6 w-64 max-w-full" />
          <Skeleton className="mt-2 h-5 w-80 max-w-full max-sm:h-10.5" />
          <Skeleton className="mt-6 h-11 w-33" />
        </div>
      ) : (
        <OffersSkeleton />
      )}
    </>
  );
}
