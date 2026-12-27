import { useEffect, useRef } from 'react';
import { Link, NavLink, ScrollRestoration, useLocation } from 'react-router';

import { AccountMenu } from '../../features/auth/components/AccountMenu';
import {
  ActivityIcon,
  BookmarkIcon,
  BoxIcon,
  CardIcon,
  LayersIcon,
  OverviewIcon,
  ReceiptIcon,
  TagIcon,
} from '../../shared/components/icons';
import { Brand } from './Brand';
import { MainContent } from './MainContent';
import { SkipLink } from './SkipLink';

const SECTIONS = [
  { to: '/admin/dashboard', label: 'Genel bakış', Icon: OverviewIcon },
  { to: '/admin/products', label: 'Ürünler', Icon: BoxIcon },
  { to: '/admin/campaigns', label: 'Kampanyalar', Icon: TagIcon },
  { to: '/admin/inventory', label: 'Stok', Icon: LayersIcon },
  { to: '/admin/reservations', label: 'Rezervasyonlar', Icon: BookmarkIcon },
  { to: '/admin/orders', label: 'Siparişler', Icon: ReceiptIcon },
  { to: '/admin/payments', label: 'Ödemeler', Icon: CardIcon },
  { to: '/admin/events', label: 'Olaylar', Icon: ActivityIcon },
];

export function AdminLayout() {
  return (
    <div data-area="admin" className="flex min-h-dvh flex-col">
      <SkipLink />
      <header className="flex flex-wrap items-center justify-between gap-x-element gap-y-2 border-b border-line bg-surface px-4 py-3 md:px-6">
        <Link
          to="/admin/dashboard"
          className="flex min-h-11 items-center gap-1.5 rounded-4 text-body-lg"
        >
          <Brand /> Yönetim
        </Link>
        <AccountMenu />
      </header>
      <div className="flex flex-1 flex-col md:flex-row">
        <Menu />
        <MainContent className="min-w-0 max-w-page p-4 pt-6 md:p-6" />
      </div>
      <ScrollRestoration />
    </div>
  );
}

/** A column beside the content; on a phone one row that scrolls sideways. */
function Menu() {
  const { pathname } = useLocation();
  const listRef = useRef<HTMLUListElement>(null);

  // Below md the current section can be outside the visible part of the row.
  useEffect(() => {
    const list = listRef.current;
    const current = list?.querySelector<HTMLElement>('[aria-current]')?.parentElement;
    if (list && current) {
      list.scrollLeft = current.offsetLeft - (list.clientWidth - current.offsetWidth) / 2;
    }
  }, [pathname]);

  return (
    // The padding of nav and link together equals that of the header, so the texts align.
    <nav
      aria-label="Yönetim menüsü"
      className="border-b border-line bg-surface md:w-56 md:shrink-0 md:border-r md:border-b-0"
    >
      {/* The end fades to show that the row goes on; the padding keeps the last item out of it. */}
      <ul
        ref={listRef}
        className="relative flex gap-1 overflow-x-auto p-1 pr-10 mask-r-from-[calc(100%-2.5rem)] [scrollbar-width:none] md:sticky md:top-0 md:flex-col md:overflow-visible md:mask-none md:p-3"
      >
        {SECTIONS.map(({ to, label, Icon }) => (
          <li key={to} className="shrink-0">
            <NavLink
              to={to}
              className="flex min-h-11 items-center gap-2.5 rounded-control px-3 whitespace-nowrap text-content-muted -outline-offset-2 hover:bg-canvas hover:text-content aria-[current=page]:bg-accent-soft aria-[current=page]:font-semibold aria-[current=page]:text-accent"
            >
              <Icon />
              {label}
            </NavLink>
          </li>
        ))}
      </ul>
    </nav>
  );
}
