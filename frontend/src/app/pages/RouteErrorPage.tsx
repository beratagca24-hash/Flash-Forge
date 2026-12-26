import { Link } from 'react-router';

import { useDocumentTitle } from '../../shared/hooks/useDocumentTitle';

/** Shown when a route fails to load or render. Error details are deliberately not displayed. */
export function RouteErrorPage({ homeTo }: { homeTo: string }) {
  useDocumentTitle('Bir sorun oluştu');

  return (
    <div role="alert">
      <h1 className="text-2xl font-semibold">Bir sorun oluştu</h1>
      <p className="mt-2">Sayfa görüntülenemedi. Lütfen daha sonra yeniden deneyin.</p>
      {/* A full page load, so that the application also recovers from a broken client state. */}
      <Link to={homeTo} reloadDocument className="mt-4 inline-block underline">
        Ana sayfaya dön
      </Link>
    </div>
  );
}
