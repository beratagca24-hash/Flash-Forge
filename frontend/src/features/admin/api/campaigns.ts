import { type QueryClient, queryOptions } from '@tanstack/react-query';

import { apiRequest } from '../../../shared/api/client';
import type { DecimalString } from '../../../shared/api/types';
import type { ListDefinition } from './adminList';
import { CAMPAIGN_STATUSES, type CampaignStatus, choicesOf } from './statuses';

export interface AdminCampaign {
  id: string;
  name: string;
  startsAt: string;
  endsAt: string;
  status: 'DRAFT' | 'PUBLISHED' | 'ENDED';
  /** By the server's clock; a published campaign is SCHEDULED, ACTIVE or ENDED. */
  effectiveStatus: CampaignStatus;
}

/** Campaigns in every state, drafts and ended ones included. */
export const ALL_CAMPAIGNS: ListDefinition = {
  path: '/admin/campaigns',
  queryKey: ['campaigns', 'admin-list'],
  filters: [
    {
      kind: 'choice',
      name: 'effectiveStatus',
      label: 'Durum',
      choices: choicesOf(CAMPAIGN_STATUSES),
    },
  ],
  sorts: [
    { field: 'createdAt', label: 'Oluşturulma', kind: 'time' },
    { field: 'startsAt', label: 'Başlangıç', kind: 'time' },
    { field: 'endsAt', label: 'Planlanan bitiş', kind: 'deadline' },
    { field: 'name', label: 'Kampanya', kind: 'text' },
  ],
  defaultSort: 'createdAt,desc',
};

export interface ListedCampaign extends AdminCampaign {
  createdAt: string;
  updatedAt: string;
}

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
