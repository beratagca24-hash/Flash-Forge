import { queryOptions } from '@tanstack/react-query';

import { apiRequest } from '../../../shared/api/client';
import type { Page } from '../../../shared/api/types';

/** Each number is the total of a list with these filters. */
const COUNTED = {
  overduePayments: '/admin/payments?status=UNKNOWN&overdue=true',
  unknownPayments: '/admin/payments?status=UNKNOWN',
  deadEvents: '/admin/events?status=DEAD_LETTER',
  pendingOrders: '/admin/orders?status=PENDING_PAYMENT',
  confirmedOrders: '/admin/orders?status=CONFIRMED',
  failedOrders: '/admin/orders?status=PAYMENT_FAILED',
  activeReservations: '/admin/reservations?status=ACTIVE',
  payingReservations: '/admin/reservations?status=PAYMENT_PENDING',
  retriedEvents: '/admin/events?status=RETRY_SCHEDULED',
  activeCampaigns: '/campaigns/active',
  productsOnSale: '/products',
} as const;

export type Counts = Record<keyof typeof COUNTED, number>;

export const countsQuery = queryOptions({
  queryKey: ['admin', 'counts'],
  queryFn: async ({ signal }) => {
    const counts = await Promise.all(
      Object.entries(COUNTED).map(async ([name, list]) => {
        const separator = list.includes('?') ? '&' : '?';
        const page = await apiRequest<Page<unknown>>(`${list}${separator}size=1`, { signal });
        return [name, page.totalElements] as const;
      }),
    );
    return Object.fromEntries(counts) as Counts;
  },
});

/** The screens that show the counted records. */
export const LISTS: Record<keyof Counts, string> = {
  ...COUNTED,
  activeCampaigns: '/admin/campaigns',
  productsOnSale: '/admin/products',
};
