import { Link, ScrollRestoration } from 'react-router';

import { AccountMenu } from '../../features/auth/components/AccountMenu';
import { MainContent } from './MainContent';
import { SkipLink } from './SkipLink';

const PAGE_COLUMN = 'mx-auto w-full max-w-page px-4 md:px-8';

export function StorefrontLayout() {
  return (
    <div data-area="storefront" className="flex min-h-dvh flex-col">
      <SkipLink />
      <header className="border-b border-line bg-surface">
        <div
          className={`${PAGE_COLUMN} flex flex-wrap items-center justify-between gap-x-element gap-y-2 py-4`}
        >
          <Link to="/" className="text-title font-semibold tracking-tight">
            FlashForge
          </Link>
          <AccountMenu />
        </div>
      </header>
      <MainContent className={`${PAGE_COLUMN} py-8 md:py-section`} />
      <footer className="border-t border-line bg-surface text-body text-content-muted">
        <div className={`${PAGE_COLUMN} py-6`}>FlashForge</div>
      </footer>
      <ScrollRestoration />
    </div>
  );
}
