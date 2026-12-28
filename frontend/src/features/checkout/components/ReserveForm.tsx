import { useQueryClient } from '@tanstack/react-query';
import { type SubmitEvent, useEffect, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router';

import { hasErrorCode } from '../../../shared/api/errors';
import { Button } from '../../../shared/components/Button';
import { useIdempotentRequest } from '../../../shared/hooks/useIdempotentRequest';
import { recheckCurrentUser } from '../../auth/api/session';
import { loginPath } from '../../auth/returnAddress';
import type { CampaignOffer } from '../../storefront/api/campaigns';
import { quantityLimit, type Reservation, reservationPath } from '../api/checkout';
import { parseQuantity, QuantityField, SingleQuantity } from './QuantityField';
import { describeReservationError, describeUnavailable, REPEAT_IS_SAFE } from './refusals';
import { RequestErrorCodes, RequestFeedback } from './RequestFeedback';

interface ReserveFormProps {
  campaignId: string;
  offer: CampaignOffer;
  /** The remembered action of this customer for this offer. */
  action: { owner: string; name: string };
  /** The offer is gone or the campaign is closed; this form may disappear with it. */
  onUnavailable: (productName: string, message: string) => void;
}

/** Reserves some of one product and leads to the reservation. */
export function ReserveForm({ campaignId, offer, action, onUnavailable }: ReserveFormProps) {
  const { productId, name, maxQuantityPerCustomer } = offer;
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const location = useLocation();
  const inputRef = useRef<HTMLInputElement>(null);
  const buttonRef = useRef<HTMLButtonElement>(null);
  /** The reservation exists, and this form is on the screen only until the next page is ready. */
  const isDone = useRef(false);
  const max = quantityLimit(maxQuantityPerCustomer);

  const reservation = useIdempotentRequest<number, Reservation>({
    request: (count) => ({
      path: '/reservations',
      body: { campaignId, items: [{ productId, quantity: count }] },
    }),
    remember: {
      ...action,
      restore: (count) => parseQuantity(String(count), quantityLimit(null)),
    },
    // The page of the reservation reads it again: a replayed answer can be out of date.
    onSuccess: ({ reservationId }) => {
      isDone.current = true;
      void navigate(reservationPath(reservationId));
    },
    onError: (error) => {
      const unavailable = describeUnavailable(error);
      if (unavailable !== undefined) {
        onUnavailable(name, unavailable);
        void queryClient.invalidateQueries({ queryKey: ['campaigns'] });
      } else if (hasErrorCode(error, 'AUTHENTICATION_REQUIRED')) {
        void navigate(loginPath({ ...location, hash: `#${productId}` }));
      } else if (hasErrorCode(error, 'ACCESS_DENIED')) {
        // Another account than this page believes, for example through another tab.
        void recheckCurrentUser(queryClient);
      }
    },
  });
  const { error, isOutcomeUnknown, restored } = reservation;
  const isBusy = reservation.isPending || reservation.isSuccess;
  const [quantity, setQuantity] = useState(String(restored ?? 1));
  const [fieldError, setFieldError] = useState<string>();
  // The limit may have become 1 after more was entered; then there is no field to correct it.
  const wanted = max === 1 && !isOutcomeUnknown ? '1' : quantity;

  // Back from the login page, which was opened for this product.
  const isReturn = location.hash === `#${productId}`;
  useEffect(() => {
    if (isReturn) {
      buttonRef.current?.focus();
    }
  }, [isReturn]);

  function handleChange(value: string) {
    setQuantity(value);
    setFieldError(undefined);
    if (error !== null) {
      reservation.reset();
    }
  }

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (isDone.current) {
      return;
    }
    // An action without a known outcome is repeated as it was, whatever the limit is now.
    const count = parseQuantity(wanted, isOutcomeUnknown ? quantityLimit(null) : max);
    if (count === undefined) {
      setFieldError(`1 ile ${max} arasında bir tam sayı girin.`);
      inputRef.current?.focus();
      return;
    }
    reservation.submit(count);
  }

  function message(): string | undefined {
    if (restored !== undefined) {
      return `${restored} adetlik önceki isteğinizin sonucu alınamadı. ${REPEAT_IS_SAFE}`;
    }
    return error === null || describeUnavailable(error) !== undefined
      ? undefined
      : describeReservationError(error, Number(wanted));
  }

  return (
    <form noValidate onSubmit={handleSubmit}>
      <div className="mb-3">
        {max > 1 ? (
          <QuantityField
            productName={name}
            value={quantity}
            max={max}
            onChange={handleChange}
            error={fieldError}
            isLocked={isBusy || isOutcomeUnknown}
            inputRef={inputRef}
          />
        ) : (
          <SingleQuantity value={wanted} />
        )}
      </div>
      <RequestFeedback message={message()} repeatReason={reservation.repeatReason} />
      <Button ref={buttonRef} type="submit" aria-disabled={isBusy} className="w-full">
        <span className="sr-only">{name}:</span>{' '}
        {isBusy ? 'Rezerve ediliyor…' : isOutcomeUnknown ? 'Yeniden dene' : 'Rezerve et'}
      </Button>
      <RequestErrorCodes error={error} />
    </form>
  );
}
