import type { SubmitEvent } from 'react';

import { hasErrorCode } from '../../../shared/api/errors';
import { TextField } from '../../../shared/components/fields';
import { useSingleMutation } from '../../../shared/hooks/useSingleMutation';
import { fromLocalInput, toLocalInput, userTimeZone } from '../../../shared/lib/dateTime';
import {
  type AdminCampaign,
  type CampaignValues,
  createCampaign,
  updateCampaign,
} from '../api/campaigns';
import {
  type FieldErrors,
  FormMessage,
  onlyErrors,
  readForm,
  textError,
  useFormErrors,
} from './forms';
import { FormPanel, SubmitButton } from './ProductForm';

const MAX_NAME_LENGTH = 200;
const LAST_TIME = '9999-12-31T23:59';
const TIME_ERROR = 'Tarihi ve saati eksiksiz girin.';
const NOT_A_DRAFT = 'Kampanya artık taslak değil; adı ve tarihleri değiştirilemez.';

type CampaignField = keyof CampaignValues;

interface CampaignFormProps {
  /** Left out for a new campaign. */
  campaign?: AdminCampaign;
  onSaved: (campaign: AdminCampaign) => void;
  /** The state of the campaign may be another one than this page shows. */
  onFailed?: () => void;
  /** Whether the fields differ from what is saved, after every change. */
  onEdit?: (isDifferent: boolean) => void;
}

/** Creates a draft, or changes one; of a change only what is different is sent. */
export function CampaignForm({ campaign, onSaved, onFailed, onEdit }: CampaignFormProps) {
  const { formRef, messageRef, problem, showFieldErrors, showMessage, showFailure } =
    useFormErrors<CampaignField>();
  const saving = useSingleMutation({
    mutationFn: (values: Partial<CampaignValues>) =>
      campaign === undefined
        ? createCampaign(values as CampaignValues)
        : updateCampaign(campaign.id, values),
    onSuccess: onSaved,
    onError: (error) => {
      onFailed?.();
      showFailure(
        error,
        {
          codes: {
            CAMPAIGN_INVALID_TRANSITION: NOT_A_DRAFT,
            CAMPAIGN_NOT_FOUND: 'Bu kampanya bulunamadı.',
            VALIDATION_FAILED: 'Bitiş, başlangıçtan sonra olmalı.',
          },
          unknownOutcome:
            campaign === undefined
              ? 'Taslağın oluşturulup oluşturulmadığı bilinmiyor. Yeniden gönderirseniz aynı adla ikinci bir taslak oluşabilir; taslakları müşteriler görmez.'
              : 'Değişikliklerin kaydedilip kaydedilmediği bilinmiyor. Yeniden göndermek güvenlidir: aynı değerler yazılır.',
        },
        hasErrorCode(error, 'VALIDATION_FAILED') ? 'endsAt' : undefined,
      );
    },
  });

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    const read = readForm(event);
    const name = read('name');
    const startsAt = fromLocalInput(read('startsAt'));
    const endsAt = fromLocalInput(read('endsAt'));
    const errors: FieldErrors<CampaignField> = onlyErrors({
      name: textError(name, 'Kampanya adını', MAX_NAME_LENGTH),
      startsAt: startsAt === undefined ? TIME_ERROR : undefined,
      endsAt:
        endsAt === undefined
          ? TIME_ERROR
          : startsAt !== undefined && endsAt <= startsAt
            ? 'Bitiş, başlangıçtan sonra olmalı.'
            : undefined,
    });
    if (showFieldErrors(errors) || startsAt === undefined || endsAt === undefined) {
      return;
    }
    const values = { name, startsAt, endsAt };
    const changes = campaign === undefined ? values : changedValues(campaign, values);
    if (Object.keys(changes).length === 0) {
      showMessage('Değişiklik yok. Kaydetmek için bir alanı değiştirin.');
    } else {
      saving.submit(changes);
    }
  }

  const time = { type: 'datetime-local', max: LAST_TIME, 'aria-required': true } as const;
  return (
    <FormPanel>
      <form
        ref={formRef}
        noValidate
        onSubmit={handleSubmit}
        onChange={({ currentTarget }) => onEdit?.(isDifferent(currentTarget))}
        className="flex flex-col gap-5"
      >
        <FormMessage problem={problem} messageRef={messageRef} />
        <TextField
          label="Kampanya adı"
          name="name"
          autoComplete="off"
          aria-required
          defaultValue={campaign?.name}
          error={problem.fields.name}
        />
        <div className="grid grid-cols-1 gap-5 sm:grid-cols-2">
          <TextField
            {...time}
            label="Başlangıç"
            name="startsAt"
            defaultValue={campaign && toLocalInput(campaign.startsAt)}
            error={problem.fields.startsAt}
          />
          <TextField
            {...time}
            label="Bitiş"
            name="endsAt"
            defaultValue={campaign && toLocalInput(campaign.endsAt)}
            error={problem.fields.endsAt}
          />
        </div>
        <p className="text-body-sm text-content-muted">
          Saatler bu cihazın saat dilimindedir ({userTimeZone()}).
        </p>
        <SubmitButton
          // Beside the form of a draft, publishing is the main action of the page.
          variant={campaign === undefined ? 'primary' : 'secondary'}
          isPending={saving.isPending}
          label={campaign === undefined ? 'Taslağı oluştur' : 'Değişiklikleri kaydet'}
          pending={campaign === undefined ? 'Oluşturuluyor…' : 'Kaydediliyor…'}
        />
      </form>
    </FormPanel>
  );
}

/** Compared as they would be saved: spaces around the name are not a change. */
function isDifferent(form: HTMLFormElement): boolean {
  return [...form.elements].some(
    (field) => field instanceof HTMLInputElement && field.value.trim() !== field.defaultValue,
  );
}

/** Times are compared as the fields show them: seconds the user cannot see are not a change. */
function changedValues(campaign: AdminCampaign, edited: CampaignValues): Partial<CampaignValues> {
  const isMoved = (field: 'startsAt' | 'endsAt') =>
    toLocalInput(edited[field]) !== toLocalInput(campaign[field]);
  return {
    ...(edited.name !== campaign.name && { name: edited.name }),
    ...(isMoved('startsAt') && { startsAt: edited.startsAt }),
    ...(isMoved('endsAt') && { endsAt: edited.endsAt }),
  };
}
