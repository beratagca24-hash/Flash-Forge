import { type ReactNode, useEffect, useRef, useState } from 'react';
import { useLocation } from 'react-router';

import { ButtonLink } from '../../../shared/components/Button';
import { AlertIcon, PersonIcon } from '../../../shared/components/icons';
import { Skeleton } from '../../../shared/components/Skeleton';
import { hasUnfinishedAction } from '../../../shared/hooks/useIdempotentRequest';
import { useCurrentUser } from '../../auth/api/currentUser';
import { loginPath } from '../../auth/returnAddress';
import type { Campaign, CampaignOffer } from '../../storefront/api/campaigns';
import { ReserveForm } from './ReserveForm';

interface Refusal {
  productName: string;
  message: string;
}

/**
 * What the visitor can do with the offers of a campaign: a customer reserves, an anonymous visitor
 * logs in first. For anyone else the notice above the offers says why there is nothing to press.
 */
export function useOfferActions({ id, effectiveStatus }: Campaign) {
  const { data: user, isError } = useCurrentUser();
  const location = useLocation();
  // Kept here, because the offer it is about may disappear from the page.
  const [refusal, setRefusal] = useState<Refusal>();
  const isActive = effectiveStatus === 'ACTIVE';

  function actionFor(offer: CampaignOffer): ReactNode {
    if (user?.role === 'CUSTOMER') {
      const actionName = `reservation:${user.id}:${id}:${offer.productId}`;
      // The outcome of an earlier request can still be asked for when the campaign is over.
      return isActive || hasUnfinishedAction(actionName) ? (
        <ReserveForm
          key={user.id}
          campaignId={id}
          offer={offer}
          actionName={actionName}
          onUnavailable={(productName, message) => setRefusal({ productName, message })}
        />
      ) : undefined;
    }
    if (!isActive) {
      return undefined;
    }
    if (user === null) {
      return (
        <ButtonLink
          to={loginPath({ ...location, hash: `#${offer.productId}` })}
          variant="secondary"
          // Three narrow cards share a tablet: the text needs the room of the padding.
          className="w-full text-body md:max-lg:px-2"
        >
          <span className="sr-only">{offer.name}:</span> Giriş yap ve rezerve et
        </ButtonLink>
      );
    }
    return user === undefined && !isError ? (
      <Skeleton className="h-11 rounded-control" />
    ) : undefined;
  }

  const notice = refusal ? (
    <RefusalNotice key={refusal.productName + refusal.message} {...refusal} />
  ) : isActive && user ? (
    user.role !== 'CUSTOMER' && (
      <Notice icon={<PersonIcon />}>
        Bu hesapla rezervasyon yapılamaz. Rezervasyon için çıkış yapıp müşteri hesabıyla giriş yapın.
      </Notice>
    )
  ) : (
    isActive &&
    isError &&
    user === undefined && (
      <Notice icon={<AlertIcon />}>
        Oturum bilgisi alınamadığı için rezervasyon şu anda açılamıyor. Sayfanın üstündeki “Oturumu
        yenile” ile yeniden deneyin.
      </Notice>
    )
  );
  return { notice, actionFor };
}

function Notice({ icon, children }: { icon: ReactNode; children: ReactNode }) {
  return (
    <div className="mb-5 flex gap-element rounded-20 bg-surface px-5 py-4 text-body leading-normal shadow-card">
      <span className="text-accent">{icon}</span>
      <div className="min-w-0 wrap-anywhere">{children}</div>
    </div>
  );
}

/** Takes the focus: the button that was pressed may be gone. */
function RefusalNotice({ productName, message }: Refusal) {
  const noticeRef = useRef<HTMLDivElement>(null);
  useEffect(() => noticeRef.current?.focus(), []);
  return (
    <div ref={noticeRef} role="alert" tabIndex={-1} className="outline-none">
      <Notice icon={<AlertIcon />}>
        <p className="font-semibold">Rezervasyon yapılmadı: {productName}</p>
        <p className="mt-1">{message}</p>
      </Notice>
    </div>
  );
}
