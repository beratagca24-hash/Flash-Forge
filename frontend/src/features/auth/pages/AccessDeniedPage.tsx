import { ButtonLink } from '../../../shared/components/Button';
import { AlertIcon } from '../../../shared/components/icons';
import { MessagePanel } from '../../../shared/components/MessagePanel';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';

export function AccessDeniedPage() {
  useDocumentTitle('Erişim izni yok');

  return (
    <main className="mx-auto max-w-page p-4 md:p-8">
      <MessagePanel
        title="Erişim izni yok"
        headingLevel={1}
        icon={<AlertIcon className="size-6" />}
        actions={<ButtonLink to="/">Ana sayfaya dön</ButtonLink>}
      >
        <p>Hesabınızın bu sayfayı görüntüleme yetkisi bulunmuyor.</p>
      </MessagePanel>
    </main>
  );
}
