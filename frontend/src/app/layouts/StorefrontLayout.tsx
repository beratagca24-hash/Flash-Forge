import { Link, ScrollRestoration, useLocation } from 'react-router';

import { AccountMenu } from '../../features/auth/components/AccountMenu';
import { useMediaQuery } from '../../shared/hooks/useMediaQuery';
import { Brand } from './Brand';
import { MainContent } from './MainContent';
import { SkipLink } from './SkipLink';

const PAGE_COLUMN = 'mx-auto w-full max-w-page px-4 md:px-8';

/** The sections of the storefront; detail pages belong to the section of their list. */
const SECTIONS = [
  { to: '/', label: 'Kampanyalar', details: '/campaigns/' },
  { to: '/products', label: 'Ürünler', details: '/products/' },
  // Always there, so that the menu does not move when the user is known; it asks for the login.
  { to: '/orders', label: 'Siparişlerim', details: '/orders/' },
];

/** From here on (Tailwind's md) the header is a single row. */
const SINGLE_ROW = '(width >= 48rem)';

export function StorefrontLayout() {
  const isSingleRow = useMediaQuery(SINGLE_ROW);
  const menu = <Menu key="menu" />;
  const account = (
    // Keeps its height while the user is unknown, so that the page does not move.
    <div key="account" className="ml-auto min-h-11 min-w-0">
      <AccountMenu />
    </div>
  );

  return (
    <div data-area="storefront" className="flex min-h-dvh flex-col">
      <SkipLink />
      <header className="border-b border-line bg-surface">
        <div
          className={`${PAGE_COLUMN} flex flex-wrap items-center gap-x-4 gap-y-2 py-3 md:gap-x-5 md:py-4 lg:gap-x-8`}
        >
          <Link to="/" className="inline-flex min-h-11 items-center rounded-8">
            <Brand className="text-heading" />
          </Link>
          {/* On a phone the menu is a row below the account. The elements are really in that order,
              so that the Tab key follows what the user sees. */}
          {isSingleRow ? [menu, account] : [account, menu]}
        </div>
      </header>
      <MainContent className={`${PAGE_COLUMN} py-6 md:py-10`} />
      <footer className="mt-8 border-t border-line bg-surface text-body md:mt-12">
        <div
          className={`${PAGE_COLUMN} flex flex-col gap-4 py-8 md:flex-row md:items-center md:justify-between`}
        >
          <div>
            <Brand className="text-body-lg" />
            <p className="mt-2 text-content-muted">Süreli kampanyalar, tek yerde.</p>
          </div>
          <ul className="flex gap-4 md:gap-6">
            {SECTIONS.map(({ to, label }) => (
              <li key={to}>
                <Link
                  to={to}
                  className="inline-flex min-h-11 min-w-11 items-center hover:text-accent hover:underline"
                >
                  {label}
                </Link>
              </li>
            ))}
          </ul>
        </div>
      </footer>
      <ScrollRestoration />
    </div>
  );
}

function Menu() {
  const { pathname } = useLocation();
  return (
    <nav aria-label="Ana menü" className="basis-full md:basis-auto">
      <ul className="flex gap-1 rounded-pill bg-canvas p-1 md:bg-transparent md:p-0">
        {SECTIONS.map(({ to, label, details }) => {
          const isPage = pathname === to;
          return (
            <li key={to} className="flex-1">
              <Link
                to={to}
                aria-current={isPage ? 'page' : pathname.startsWith(details) || undefined}
                data-label={label}
                // The hidden bold copy keeps the width, so that the other sections do not move.
                className="flex min-h-11 flex-col items-center justify-center rounded-control after:invisible after:h-0 after:overflow-hidden after:font-semibold after:content-[attr(data-label)] px-2 text-content-muted transition-colors hover:text-content motion-reduce:transition-none aria-[current]:bg-surface aria-[current]:font-semibold aria-[current]:text-content md:px-3 md:aria-[current]:bg-canvas lg:px-4"
              >
                {label}
              </Link>
            </li>
          );
        })}
      </ul>
    </nav>
  );
}
