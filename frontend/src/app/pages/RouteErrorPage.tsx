import { Link } from 'react-router';

import { useDocumentTitle } from '../../shared/hooks/useDocumentTitle';

/** Shown when a route fails to load or render. Error details are deliberately not displayed. */
export function RouteErrorPage({ homeTo }: { homeTo: string }) {
  useDocumentTitle('Bir sorun oluştu');

  return (
    <div role="alert" className="rounded-panel bg-surface p-6 shadow-card md:p-8">
      <h1 className="text-title font-semibold tracking-tight">Bir sorun oluştu</h1>
      <p className="mt-element text-content-muted">
        Sayfa görüntülenemedi. Lütfen daha sonra yeniden deneyin.
      </p>
      {/* A full page load, so that the application also recovers from a broken client state. */}
      <Link
        to={homeTo}
        reloadDocument
        className="mt-6 inline-block rounded-control bg-accent px-5 py-2.5 text-on-accent"
      >
        Ana sayfaya dön
      </Link>
    </div>
  );
}
