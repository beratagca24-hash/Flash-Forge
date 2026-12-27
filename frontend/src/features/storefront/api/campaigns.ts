import { keepPreviousData, queryOptions } from '@tanstack/react-query';

import { apiRequest } from '../../../shared/api/client';
import { serverClock } from '../../../shared/api/serverClock';
import type { DecimalString, Page } from '../../../shared/api/types';

/** One featured campaign and four rows of two. */
const CAMPAIGNS_PER_PAGE = 9;

export interface CampaignOffer {
  productId: string;
  sku: string;
  name: string;
  /** The regular price. */
  unitPrice: DecimalString;
  /** The price in the campaign; at most the regular price. */
  salePrice: DecimalString;
  currency: string;
  /** Null: no limit. */
  maxQuantityPerCustomer: number | null;
}

export interface Campaign {
  id: string;
  name: string;
  startsAt: string;
  /** The planned end: a campaign can be ended earlier. */
  endsAt: string;
  /** Decided by the server; never derived from the times above. */
  effectiveStatus: 'SCHEDULED' | 'ACTIVE' | 'ENDED';
  offers: CampaignOffer[];
}

/** The active campaigns; the server puts the one that ends first at the top. */
export function activeCampaignsQuery(page: number) {
  return queryOptions({
    queryKey: ['campaigns', 'active', { page }],
    queryFn: ({ signal }) =>
      apiRequest<Page<Campaign>>(`/campaigns/active?page=${page}&size=${CAMPAIGNS_PER_PAGE}`, {
        signal,
      }),
    placeholderData: keepPreviousData,
    refetchInterval: ({ state }) =>
      statusCheckDelay(state.data?.items ?? [], state.status === 'error'),
  });
}

export function campaignQuery(campaignId: string) {
  return queryOptions({
    queryKey: ['campaigns', 'detail', campaignId],
    queryFn: ({ signal }) =>
      apiRequest<Campaign>(`/campaigns/${encodeURIComponent(campaignId)}`, { signal }),
    refetchInterval: ({ state }) =>
      statusCheckDelay(state.data ? [state.data] : [], state.status === 'error'),
  });
}

const CHECK_AGAIN_MS = 2_000;
const CHECK_AGAIN_AFTER_ERROR_MS = 15_000;
/** Browser timers overflow after 24.8 days and would then fire at once. */
const MAX_DELAY_MS = 3_600_000;

/**
 * How long to wait before asking for the campaigns again: until the first of them starts or ends
 * by the server's clock, and then repeatedly until the server reports the change. False when no
 * change is ahead.
 */
export function statusCheckDelay(campaigns: Campaign[], hasFailed: boolean): number | false {
  const changes = campaigns
    .filter(({ effectiveStatus }) => effectiveStatus !== 'ENDED')
    .map(({ effectiveStatus, startsAt, endsAt }) =>
      Date.parse(effectiveStatus === 'SCHEDULED' ? startsAt : endsAt),
    );
  if (changes.length === 0) {
    return false;
  }
  const remaining = Math.min(...changes) - serverClock.now();
  if (remaining > 0) {
    return Math.min(remaining, MAX_DELAY_MS);
  }
  return hasFailed ? CHECK_AGAIN_AFTER_ERROR_MS : CHECK_AGAIN_MS;
}
