import { useEffect, useRef } from 'react';
import { Outlet, useLocation } from 'react-router';

import { MAIN_CONTENT_ID } from './mainContentId';

/**
 * The main landmark of a layout. After a client-side navigation it takes the focus, because the
 * link that had it may be gone and the browser does not announce the new page by itself.
 */
export function MainContent({ className }: { className: string }) {
  const { pathname } = useLocation();
  const mainRef = useRef<HTMLElement>(null);
  const focusedPathname = useRef(pathname);

  useEffect(() => {
    if (focusedPathname.current !== pathname) {
      focusedPathname.current = pathname;
      mainRef.current?.focus();
    }
  }, [pathname]);

  return (
    <main
      ref={mainRef}
      id={MAIN_CONTENT_ID}
      tabIndex={-1}
      className={`flex-1 outline-none ${className}`}
    >
      <Outlet />
    </main>
  );
}
