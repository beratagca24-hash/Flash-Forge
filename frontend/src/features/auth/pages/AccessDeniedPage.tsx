import { Link } from 'react-router';

import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';

export function AccessDeniedPage() {
  useDocumentTitle('Erişim izni yok');

  return (
    <main className="mx-auto max-w-page p-4 md:p-8">
      <section className="rounded-panel bg-surface p-6 shadow-card md:p-8">
        <h1 className="text-title font-semibold tracking-tight">Erişim izni yok</h1>
        <p className="mt-element text-content-muted">
          Hesabınızın bu sayfayı görüntüleme yetkisi bulunmuyor.
        </p>
        <Link
          to="/"
          className="mt-6 inline-block rounded-control bg-accent px-5 py-2.5 text-on-accent"
        >
          Ana sayfaya dön
        </Link>
      </section>
    </main>
  );
}
