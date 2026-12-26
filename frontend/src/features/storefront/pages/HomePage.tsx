import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';

export function HomePage() {
  useDocumentTitle('Ana sayfa');

  return (
    <>
      <h1 className="text-2xl font-semibold">Ana sayfa</h1>
      <p className="mt-2">Ürün ve kampanya sayfaları henüz hazır değil.</p>
    </>
  );
}
