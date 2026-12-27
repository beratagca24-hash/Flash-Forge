import type { Page } from '@playwright/test';

import { account, type Role } from './api';
import { expect } from './test';

/**
 * Fills in the login form, which has to be open, and waits until it has been answered: then the password field is
 * empty (refused) or gone (logged in).
 *
 * When a test fails, Playwright writes the page with the values of its fields to test-results/, passwords included. So
 * a password never stays in the form when something goes wrong here.
 */
export async function logInWithForm(page: Page, role: Role, password = account(role).password) {
  const passwordField = page.getByLabel('Parola');
  await page.getByLabel('E-posta').fill(account(role).email);
  await expect(passwordField).toBeEditable();
  try {
    await passwordField.fill(password);
    // Both limits end before the test does; afterwards the field could not be emptied any more.
    await page
      .getByRole('main')
      .getByRole('button', { name: 'Giriş yap', exact: true })
      .click({ timeout: 10_000 });
    await page.waitForFunction(
      () => !document.querySelector<HTMLInputElement>('input[type="password"]')?.value,
      undefined,
      { timeout: 20_000 },
    );
  } catch (error) {
    await page.evaluate(() => {
      document.querySelectorAll('input').forEach((input) => (input.value = ''));
    });
    throw error;
  }
}
