import '@testing-library/jest-dom/vitest';
import { cleanup, configure } from '@testing-library/react';
import { afterEach, beforeEach, vi } from 'vitest';

// While many files run at once, the first render of a file sometimes took longer than the default second.
configure({ asyncUtilTimeout: 4_000 });

// Vitest globals are off, so Testing Library cannot register its own cleanup.
afterEach(cleanup);

// jsdom has no media queries: no query matches unless a test says otherwise.
beforeEach(() => {
  vi.stubGlobal('matchMedia', () => Object.assign(new EventTarget(), { matches: false }));
});

/**
 * jsdom does not implement modal dialogs. This does what the browser does and the application relies
 * on: the first control gets the focus, Escape asks with "cancel", and closing gives the focus back.
 */
const openedBy = new WeakMap<HTMLDialogElement, Element | null>();

function askOnEscape(event: KeyboardEvent) {
  const dialog = event.currentTarget as HTMLDialogElement;
  if (event.key === 'Escape' && dialog.dispatchEvent(new Event('cancel', { cancelable: true }))) {
    dialog.close();
  }
}

HTMLDialogElement.prototype.showModal = function showModal(this: HTMLDialogElement) {
  openedBy.set(this, document.activeElement);
  this.setAttribute('open', '');
  this.addEventListener('keydown', askOnEscape);
  this.querySelector<HTMLElement>('input:enabled, textarea, select, button')?.focus();
};

HTMLDialogElement.prototype.close = function close(this: HTMLDialogElement) {
  this.removeAttribute('open');
  this.removeEventListener('keydown', askOnEscape);
  const opener = openedBy.get(this);
  if (opener instanceof HTMLElement) {
    opener.focus();
  }
};
