import { useQueryClient } from '@tanstack/react-query';

import { invalidateRecords, replayEvent } from '../api/operations';
import type { AdminEvent } from '../api/records';
import { EVENT_TYPES, labelOf } from '../api/statuses';
import { ActionDialog } from './ActionDialog';
import { ShortId } from './RecordId';

interface ReplayDialogProps {
  event: AdminEvent;
  onClose: () => void;
  onDone: () => void;
}

/** Puts an event that was given up back into the queue (OUT-005). */
export function ReplayDialog({ event, onClose, onDone }: ReplayDialogProps) {
  const queryClient = useQueryClient();
  return (
    <ActionDialog
      title="Olay yeniden işlensin mi?"
      subject={
        <>
          {labelOf(EVENT_TYPES, event.eventType)} <ShortId id={event.eventId} />
        </>
      }
      action="Yeniden işle"
      pending="Kuyruğa alınıyor…"
      perform={() => replayEvent(event.eventId)}
      errorTexts={{
        codes: {
          EVENT_NOT_REPLAYABLE:
            'Olay kuyruğa alınmadı: artık “İşlenemedi” durumunda değil. Başka biri az önce kuyruğa almış olabilir. Pencereyi kapatıp güncel duruma bakın.',
          EVENT_NOT_FOUND: 'Bu olay bulunamadı.',
        },
        unknownOutcome:
          'Olayın kuyruğa alınıp alınmadığı bilinmiyor. Pencereyi kapatıp olayın durumuna bakın; hâlâ “İşlenemedi” ise yeniden deneyin.',
      }}
      onDone={() => {
        invalidateRecords(queryClient);
        onDone();
      }}
      onFailed={() => invalidateRecords(queryClient)}
      onClose={onClose}
    >
      <p className="mt-2 leading-normal text-content-muted">
        Olay yeniden kuyruğa alınır ve birkaç saniye içinde işlenir. Deneme sayısı sıfırlanır; son
        hata listeden silinir, denetim kaydında kalır. Olayın etkisi iki kez uygulanmaz.
      </p>
      <p className="mt-2 leading-normal text-content-muted">
        Hatanın nedeni sürüyorsa olay yine işlenemez.
      </p>
    </ActionDialog>
  );
}
