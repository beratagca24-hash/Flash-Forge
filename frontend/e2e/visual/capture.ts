import { expect, type Locator, type Page, type Route, test } from '@playwright/test';

const VIEWPORTS = [
  { width: 360, height: 800 },
  { width: 768, height: 1024 },
  { width: 1280, height: 800 },
];
export const UNKNOWN_ID = '00000000-0000-4000-8000-000000000000';

export interface Capture {
  path: string;
  /** Visible exactly when the wanted state is reached. */
  ready: (page: Page) => Locator;
  /** Runs before the page is opened, for example to answer a request. */
  prepare?: (page: Page) => Promise<unknown>;
  /** Runs after the page is ready. The returned locator, if any, is waited for as well. */
  act?: (page: Page) => Promise<Locator | void>;
}

/** Returns the function that defines a test, which takes one screenshot per viewport. */
export function captureInto(area: 'storefront' | 'admin' | 'checkout' | 'operations') {
  return (screen: string, state: string, describeCapture: () => Capture) => {
    test(`${screen}: ${state}`, async ({ page }) => {
      const { path, ready, prepare, act } = describeCapture();
      await prepare?.(page);
      for (const viewport of VIEWPORTS) {
        await page.setViewportSize(viewport);
        await page.goto(path);
        await ready(page).waitFor();
        const reached = await act?.(page);
        await reached?.waitFor();
        const contentWidth = await page.evaluate(() => document.documentElement.scrollWidth);
        expect(contentWidth, 'the page must not scroll horizontally').toBe(viewport.width);
        await page.screenshot({
          path: `screenshots/${area}/${screen}--${state}--${viewport.width}.png`,
          // A dialog covers what is on the screen, not the rest of the page.
          fullPage: (await page.getByRole('dialog').count()) === 0,
        });
      }
    });
  };
}

export const heading = (name: string | RegExp) => (page: Page) =>
  page.getByRole('heading', { name, exact: true });
export const text = (value: string) => (page: Page) => page.getByText(value);

export function problem(status: number, code: string, headers: Record<string, string> = {}) {
  return (route: Route) =>
    route.fulfill({
      status,
      contentType: 'application/problem+json',
      headers,
      json: { status, code, correlationId: '3bfc3b8d-6eae-4d36-9d63-8ab8c4db91a1' },
    });
}

export const BUSY = problem(503, 'SERVICE_BUSY', { 'Retry-After': '30' });
export const NO_ANSWER = () => undefined;
export const BUSY_NOTICE = 'Sistem şu anda yoğun, yeniden deneniyor…';

/** Answers the requests to an API path whose query contains all the given values. */
export function answerRequest(
  api: string,
  query: Record<string, string>,
  answer: (route: Route) => unknown,
) {
  return (page: Page) =>
    page.route(
      ({ pathname, searchParams }) =>
        pathname === `/api/v1${api}` &&
        Object.entries(query).every(([name, value]) => searchParams.get(name) === value),
      answer,
    );
}

/** Lets jumpAhead move the clock of the browser; part of "prepare". */
export async function installClock(page: Page) {
  await page.clock.install();
  let isSilent = false;
  page.on('framenavigated', () => (isSilent = false));
  await page.exposeFunction('silenceServer', () => (isSilent = true));
  await page.route('**/api/v1/**', (route) => (isSilent ? undefined : route.fallback()));
}

/** Until the next page load the server is silent, because any answer would put the clock right. */
export async function jumpAhead(page: Page, milliseconds: number) {
  await page.evaluate('silenceServer()');
  await page.clock.fastForward(milliseconds);
}
