import { type QueryClient, queryOptions } from '@tanstack/react-query';

import { apiRequest } from '../../../shared/api/client';
import type { DecimalString } from '../../../shared/api/types';
import { readUserStorage, writeUserStorage } from '../../../shared/lib/userStorage';
import { isUuid } from '../../../shared/lib/uuid';
import type { ListDefinition } from './adminList';
import type { CampaignStatus } from './statuses';

export interface AdminCampaign {
  id: string;
  name: string;
  startsAt: string;
  endsAt: string;
  status: 'DRAFT' | 'PUBLISHED' | 'ENDED';
  /** By the server's clock; a published campaign is SCHEDULED, ACTIVE or ENDED. */
  effectiveStatus: CampaignStatus;
}

/** The only list of campaigns that the API has. */
export const ACTIVE_CAMPAIGNS: ListDefinition = {
  path: '/campaigns/active',
  queryKey: ['campaigns', 'admin-active'],
  filters: [],
  sorts: [
    { field: 'endsAt', label: 'Bitiş', kind: 'deadline' },
    { field: 'startsAt', label: 'Başlangıç', kind: 'time' },
    { field: 'name', label: 'Kampanya', kind: 'text' },
  ],
  defaultSort: 'endsAt,asc',
};

export function adminCampaignQuery(campaignId: string) {
  return queryOptions({
    queryKey: ['admin', 'campaign', campaignId],
    queryFn: ({ signal }) =>
      apiRequest<AdminCampaign>(`/admin/campaigns/${encodeURIComponent(campaignId)}`, { signal }),
  });
}

export interface CampaignValues {
  name: string;
  /** Instants. */
  startsAt: string;
  endsAt: string;
}

export function createCampaign(campaign: CampaignValues): Promise<AdminCampaign> {
  return apiRequest('/admin/campaigns', { method: 'POST', body: campaign });
}

/** Only a draft can be changed. Fields left out stay as they are. */
export function updateCampaign(
  campaignId: string,
  changes: Partial<CampaignValues>,
): Promise<AdminCampaign> {
  return apiRequest(`/admin/campaigns/${encodeURIComponent(campaignId)}`, {
    method: 'PATCH',
    body: changes,
  });
}

export function moveCampaign(campaignId: string, step: 'publish' | 'end'): Promise<AdminCampaign> {
  return apiRequest(`/admin/campaigns/${encodeURIComponent(campaignId)}/${step}`, {
    method: 'POST',
  });
}

export interface OfferTerms {
  salePrice: DecimalString;
  /** Null: no limit. */
  maxQuantityPerCustomer: number | null;
}

/** Adds the product to the campaign, or replaces its price and its limit. */
export function putOffer(
  campaignId: string,
  productId: string,
  terms: OfferTerms,
): Promise<OfferTerms & { campaignId: string; productId: string }> {
  return apiRequest(
    `/admin/campaigns/${encodeURIComponent(campaignId)}/products/${encodeURIComponent(productId)}`,
    { method: 'PUT', body: terms },
  );
}

/** Everything that shows this campaign, also in the storefront. */
export function invalidateCampaigns(queryClient: QueryClient, campaignId: string): void {
  void queryClient.invalidateQueries({ queryKey: ['campaigns'] });
  void queryClient.invalidateQueries({ queryKey: ['admin', 'campaign', campaignId] });
}

const RECENT = 'recent-campaigns';
const MAX_RECENT = 10;

/**
 * The IDs of the campaigns opened last, newest first. Only IDs are stored: names and states come
 * from the API each time. The storage can be changed by anyone at this browser, so it is checked.
 */
export function readRecentCampaigns(): string[] {
  const ids = (readUserStorage(RECENT) ?? '').split(',').filter(isUuid);
  return [...new Set(ids)].slice(0, MAX_RECENT);
}

export function rememberCampaign(campaignId: string): void {
  const ids = [campaignId, ...readRecentCampaigns().filter((id) => id !== campaignId)];
  writeUserStorage(RECENT, ids.slice(0, MAX_RECENT).join(','));
}
