import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef } from 'react';

import { describeWriteError } from '../../../shared/api/errorMessage';
import { serverClock } from '../../../shared/api/serverClock';
import { Button } from '../../../shared/components/Button';
import { DateTime } from '../../../shared/components/DateTime';
import { ErrorCodes } from '../../../shared/components/ErrorPanel';
import { ErrorText } from '../../../shared/components/ErrorText';
import { useSingleMutation } from '../../../shared/hooks/useSingleMutation';
import { type AdminCampaign, invalidateCampaigns, moveCampaign } from '../api/campaigns';
import { Dialog, DialogActions } from './Dialog';
import { MESSAGE_BOX } from './forms';

export type CampaignStep = 'publish' | 'end';

const STEPS = {
  publish: {
    title: 'Kampanya yayınlansın mı?',
    text: 'Yayınlandıktan sonra bu ad ve tarihler değiştirilemez, kampanya taslağa geri alınamaz. Ürünler ve fiyatlar kampanya bitene kadar değiştirilebilir.',
    action: 'Kampanyayı yayınla',
    pending: 'Yayınlanıyor…',
    refused:
      'Kampanya yayınlanamadı. Kampanyada en az bir ürün olmalı ve kampanya hâlâ taslak olmalı.',
  },
  end: {
    title: 'Kampanya bitirilsin mi?',
    text: 'Kampanya hemen sona erer ve yeniden açılamaz. Yeni rezervasyon yapılamaz; açık rezervasyonlar kendi süreleri dolana kadar siparişe dönüştürülebilir.',
    action: 'Kampanyayı bitir',
    pending: 'Bitiriliyor…',
    refused: 'Kampanya zaten sona ermiş.',
  },
};

interface CampaignStepDialogProps {
  campaign: AdminCampaign;
  step: CampaignStep;
  onClose: () => void;
  onDone: () => void;
}

/** Asks before a step that cannot be undone. */
export function CampaignStepDialog({ campaign, step, onClose, onDone }: CampaignStepDialogProps) {
  const queryClient = useQueryClient();
  const messageRef = useRef<HTMLDivElement>(null);
  const { title, text, action, pending, refused } = STEPS[step];
  const { submit, isPending, error } = useSingleMutation({
    mutationFn: () => moveCampaign(campaign.id, step),
    onSuccess: () => {
      invalidateCampaigns(queryClient, campaign.id);
      onDone();
    },
    // Whatever happened, the page behind the dialog shows the state that the server has now.
    onError: () => invalidateCampaigns(queryClient, campaign.id),
  });

  useEffect(() => {
    if (error !== null) {
      messageRef.current?.focus();
    }
  }, [error]);

  return (
    <Dialog title={title} isBusy={isPending} onClose={onClose}>
      <p className="mt-3 font-semibold wrap-anywhere">{campaign.name}</p>
      <p className="mt-2 leading-normal text-content-muted">{text}</p>
      {step === 'publish' && (
        <dl className="mt-4 grid grid-cols-[auto_1fr] gap-x-6 gap-y-2 rounded-control bg-canvas px-4 py-3">
          <dt className="text-content-muted">Başlangıç</dt>
          <dd className="font-semibold">
            <DateTime instant={campaign.startsAt} />
          </dd>
          <dt className="text-content-muted">Bitiş</dt>
          <dd className="font-semibold">
            <DateTime instant={campaign.endsAt} />
          </dd>
        </dl>
      )}
      {step === 'publish' && Date.parse(campaign.endsAt) <= serverClock.now() && (
        <p className="mt-2 leading-normal font-semibold">
          Bitiş zamanı geçmiş: kampanya yayınlanınca sona ermiş sayılır.
        </p>
      )}
      <div
        ref={messageRef}
        role="alert"
        tabIndex={-1}
        className={`${MESSAGE_BOX} mt-4`}
      >
        {error !== null && (
          <>
            <ErrorText>
              {describeWriteError(error, {
                codes: {
                  CAMPAIGN_INVALID_TRANSITION: refused,
                  CAMPAIGN_NOT_FOUND: 'Bu kampanya bulunamadı.',
                },
                unknownOutcome:
                  'İşlemin tamamlanıp tamamlanmadığı bilinmiyor. Pencereyi kapatıp kampanyanın güncel durumuna bakın.',
              })}
            </ErrorText>
            <ErrorCodes error={error} />
          </>
        )}
      </div>
      <DialogActions>
        <Button
          variant="secondary"
          aria-disabled={isPending}
          onClick={isPending ? undefined : onClose}
        >
          {error === null ? 'Vazgeç' : 'Kapat'}
        </Button>
        <Button
          variant={step === 'end' ? 'danger' : 'primary'}
          aria-disabled={isPending}
          onClick={() => submit()}
        >
          {isPending ? pending : action}
        </Button>
      </DialogActions>
    </Dialog>
  );
}
