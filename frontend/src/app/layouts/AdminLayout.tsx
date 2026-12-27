import { Link, NavLink, ScrollRestoration } from 'react-router';

import { AccountMenu } from '../../features/auth/components/AccountMenu';
import { Brand } from './Brand';
import { MainContent } from './MainContent';
import { SkipLink } from './SkipLink';

export function AdminLayout() {
  return (
    <div data-area="admin" className="flex min-h-dvh flex-col">
      <SkipLink />
      <header className="flex flex-wrap items-center justify-between gap-x-element gap-y-2 border-b border-line bg-surface px-4 py-3 md:px-6">
        <Link to="/admin/dashboard" className="flex items-center gap-1.5 rounded-4 text-body-lg">
          <Brand /> Yönetim
        </Link>
        <AccountMenu />
      </header>
      <div className="flex flex-1 flex-col md:flex-row">
        {/* The padding of nav and link together equals that of the header, so the texts align. */}
        <nav
          aria-label="Yönetim menüsü"
          className="border-b border-line bg-surface p-1 md:w-56 md:border-r md:border-b-0 md:p-3"
        >
          <ul>
            <li>
              <NavLink
                to="/admin/dashboard"
                className="block rounded-control px-3 py-2 hover:bg-canvas aria-[current=page]:bg-canvas aria-[current=page]:font-semibold"
              >
                Genel bakış
              </NavLink>
            </li>
          </ul>
        </nav>
        <MainContent className="p-4 md:p-6" />
      </div>
      <ScrollRestoration />
    </div>
  );
}
