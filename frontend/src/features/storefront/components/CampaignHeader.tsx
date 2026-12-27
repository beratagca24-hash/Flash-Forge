import type { ReactNode } from 'react';

import { Badge } from '../../../shared/components/Badge';
import { ButtonLink } from '../../../shared/components/Button';
import { CountdownPanel } from '../../../shared/components/Countdown';
import { DateTime } from '../../../shared/components/DateTime';
import type { Campaign } from '../api/campaigns';

const STATUS_NAMES: Record<Campaign['effectiveStatus'], string> = {
  SCHEDULED: 'Yakında',
  ACTIVE: 'Aktif',
  ENDED: 'Sona erdi',
};

/** Name, status and times. The panel is dark while there is a time to wait for. */
export function CampaignHeader({ campaign }: { campaign: Campaign }) {
  const { name, startsAt, endsAt, effectiveStatus } = campaign;
  const hasEnded = effectiveStatus === 'ENDED';
  return (
    <header
      className={`grid grid-cols-1 gap-7 rounded-panel p-5 shadow-card sm:p-8 md:grid-cols-[1fr_auto] md:items-center md:gap-8 lg:gap-10 lg:p-10 ${hasEnded ? 'bg-surface' : 'bg-inverse text-on-inverse'}`}
    >
      <div>
        {/* Announces a new status that the page received while it was open. */}
        <div role="status">
          <Badge tone={hasEnded ? 'neutral' : 'inverse'}>{STATUS_NAMES[effectiveStatus]}</Badge>
        </div>
        <h1 className="mt-4 text-title font-semibold tracking-tight text-balance wrap-anywhere md:text-display">
          {name}
        </h1>
        <dl className="mt-5 flex flex-wrap gap-x-4 gap-y-3 text-body sm:gap-x-6 lg:gap-x-10">
          <Time label="Başlangıç" isInverse={!hasEnded}>
            <DateTime instant={startsAt} />
          </Time>
          {/* A campaign can be ended earlier than planned, and the API only knows the plan. */}
          <Time label={hasEnded ? 'Planlanan bitiş' : 'Bitiş'} isInverse={!hasEnded}>
            <DateTime instant={endsAt} />
          </Time>
        </dl>
      </div>
      {effectiveStatus === 'ACTIVE' && (
        <CountdownPanel
          label="Kampanyanın bitmesine"
          until={endsAt}
          overLabel="Kampanya süresi doldu"
        />
      )}
      {effectiveStatus === 'SCHEDULED' && (
        <CountdownPanel
          label="Kampanyanın başlamasına"
          until={startsAt}
          overLabel="Başlangıç zamanı geldi"
        />
      )}
      {hasEnded && <ButtonLink to="/">Aktif kampanyalara göz at</ButtonLink>}
    </header>
  );
}

interface TimeProps {
  label: string;
  isInverse: boolean;
  children: ReactNode;
}

function Time({ label, isInverse, children }: TimeProps) {
  return (
    <div>
      <dt className={isInverse ? 'text-on-inverse-accent' : 'text-content-muted'}>{label}</dt>
      <dd className="mt-1 font-semibold whitespace-nowrap">{children}</dd>
    </div>
  );
}
