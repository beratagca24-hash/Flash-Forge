import { Link } from 'react-router';

import { useDocumentTitle } from '../../shared/hooks/useDocumentTitle';

export function NotFoundPage({ homeTo }: { homeTo: string }) {
  useDocumentTitle('Sayfa bulunamadı');

  return (
    <section className="rounded-panel bg-surface p-6 shadow-card md:p-8">
      <h1 className="text-title font-semibold tracking-tight">Sayfa bulunamadı</h1>
      <p className="mt-element text-content-muted">Aradığınız sayfa yok veya taşınmış olabilir.</p>
      <Link
        to={homeTo}
        className="mt-6 inline-block rounded-control bg-accent px-5 py-2.5 text-on-accent"
      >
        Ana sayfaya dön
      </Link>
    </section>
  );
}
