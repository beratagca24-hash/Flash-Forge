import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';

export function HomePage() {
  useDocumentTitle('Ana sayfa');

  return (
    <section className="rounded-panel bg-surface p-6 shadow-card md:p-8">
      <h1 className="text-title font-semibold tracking-tight">Ana sayfa</h1>
      <p className="mt-element text-content-muted">Ürün ve kampanya sayfaları henüz hazır değil.</p>
    </section>
  );
}
