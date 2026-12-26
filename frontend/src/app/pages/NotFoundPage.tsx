import { Link } from 'react-router';

import { useDocumentTitle } from '../../shared/hooks/useDocumentTitle';

export function NotFoundPage({ homeTo }: { homeTo: string }) {
  useDocumentTitle('Sayfa bulunamadı');

  return (
    <>
      <h1 className="text-2xl font-semibold">Sayfa bulunamadı</h1>
      <p className="mt-2">Aradığınız sayfa yok veya taşınmış olabilir.</p>
      <Link to={homeTo} className="mt-4 inline-block underline">
        Ana sayfaya dön
      </Link>
    </>
  );
}
