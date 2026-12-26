import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';

export function DashboardPage() {
  useDocumentTitle('Genel bakış');

  return (
    <>
      <h1 className="text-2xl font-semibold">Genel bakış</h1>
      <p className="mt-2">Yönetim ekranları henüz hazır değil.</p>
    </>
  );
}
