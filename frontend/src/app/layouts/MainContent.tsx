import { useEffect, useRef } from 'react';
import { NavigationType, Outlet, useLocation, useNavigationType } from 'react-router';

import { MAIN_CONTENT_ID } from './mainContentId';

/**
 * The main landmark of a layout. After a client-side navigation it takes the focus, because the
 * link that had it may be gone and the browser does not announce the new page by itself. A page
 * that focused something of its own, such as a form field, keeps that.
 */
export function MainContent({ className }: { className: string }) {
  const { pathname } = useLocation();
  const isFirstPage = useNavigationType() === NavigationType.Pop;
  const mainRef = useRef<HTMLElement>(null);
  const focusedPathname = useRef(isFirstPage ? pathname : null);

  useEffect(() => {
    if (focusedPathname.current !== pathname) {
      focusedPathname.current = pathname;
      const main = mainRef.current;
      if (!main?.contains(document.activeElement)) {
        // Otherwise the browser would scroll the header, with the menu, out of the view.
        main?.focus({ preventScroll: true });
      }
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
