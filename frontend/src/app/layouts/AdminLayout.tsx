import { Link, NavLink, ScrollRestoration } from 'react-router';

import { MainContent } from './MainContent';
import { SkipLink } from './SkipLink';

export function AdminLayout() {
  return (
    <div className="flex min-h-dvh flex-col">
      <SkipLink />
      <header className="border-b px-4 py-3 md:px-8">
        <Link to="/admin/dashboard" className="text-lg font-semibold">
          FlashForge Yönetim
        </Link>
      </header>
      <div className="flex flex-1 flex-col md:flex-row">
        <nav aria-label="Yönetim menüsü" className="border-b p-4 md:w-56 md:border-r md:border-b-0">
          <ul>
            <li>
              <NavLink to="/admin/dashboard" className="aria-[current=page]:font-semibold">
                Genel bakış
              </NavLink>
            </li>
          </ul>
        </nav>
        <MainContent />
      </div>
      <ScrollRestoration />
    </div>
  );
}
