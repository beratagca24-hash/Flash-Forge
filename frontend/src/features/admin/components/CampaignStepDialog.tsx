import { useQueryClient } from '@tanstack/react-query';

import { serverClock } from '../../../shared/api/serverClock';
import { DateTime } from '../../../shared/components/DateTime';
import { type AdminCampaign, invalidateCampaigns, moveCampaign } from '../api/campaigns';
import { ActionDialog } from './ActionDialog';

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
  const { title, text, action, pending, refused } = STEPS[step];
  return (
    <ActionDialog
      title={title}
      subject={campaign.name}
      action={action}
      pending={pending}
      isDangerous={step === 'end'}
      canRepeat
      perform={() => moveCampaign(campaign.id, step)}
      errorTexts={{
        codes: {
          CAMPAIGN_INVALID_TRANSITION: refused,
          CAMPAIGN_NOT_FOUND: 'Bu kampanya bulunamadı.',
        },
        unknownOutcome:
          'İşlemin tamamlanıp tamamlanmadığı bilinmiyor. Pencereyi kapatıp kampanyanın güncel durumuna bakın.',
      }}
      onDone={() => {
        invalidateCampaigns(queryClient, campaign.id);
        onDone();
      }}
      onFailed={() => invalidateCampaigns(queryClient, campaign.id)}
      onClose={onClose}
    >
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
    </ActionDialog>
  );
}
