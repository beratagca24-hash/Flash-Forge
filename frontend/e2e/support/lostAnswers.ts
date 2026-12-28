import type { Page } from '@playwright/test';

/** What the browser asked for with POST on one path. */
export interface Attempts {
  /** The Idempotency-Key of each request, in order. */
  keys: (string | undefined)[];
  /** Whether each answer that arrived was the stored one of an earlier request. */
  replayed: boolean[];
}

/**
 * Lets every POST to an API path reach the backend, and then loses the answers of the first ones on the way back, as
 * a broken connection does. afterLoss is what happens before the browser notices.
 */
export async function loseAnswers(
  page: Page,
  path: string,
  count: number,
  afterLoss?: () => Promise<void>,
): Promise<Attempts> {
  const attempts: Attempts = { keys: [], replayed: [] };
  await page.route(`**/api/v1${path}`, async (route) => {
    const request = route.request();
    if (request.method() !== 'POST') {
      return route.fallback();
    }
    const number = attempts.keys.push(request.headers()['idempotency-key']);
    const response = await route.fetch();
    if (number <= count) {
      await afterLoss?.();
      return route.abort('connectionreset');
    }
    attempts.replayed.push(response.headers()['idempotent-replayed'] === 'true');
    return route.fulfill({ response });
  });
  return attempts;
}

/** Holds the POST requests to an API path back until they are released, and counts them. */
export async function holdRequests(page: Page, path: string) {
  let release = () => {};
  const released = new Promise<void>((resolve) => {
    release = resolve;
  });
  const requests: string[] = [];
  await page.route(`**/api/v1${path}`, async (route) => {
    if (route.request().method() === 'POST') {
      requests.push(route.request().url());
      await released;
    }
    await route.continue();
  });
  return { requests, release };
}
