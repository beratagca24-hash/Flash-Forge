import { ButtonLink } from '../../../shared/components/Button';
import { AlertIcon } from '../../../shared/components/icons';
import { MessagePanel } from '../../../shared/components/MessagePanel';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { useCurrentUser } from '../api/currentUser';

export function AccessDeniedPage() {
  useDocumentTitle('Erişim izni yok');
  const { data: user } = useCurrentUser();

  return (
    <main className="mx-auto max-w-page p-4 md:p-8">
      <MessagePanel
        title="Erişim izni yok"
        headingLevel={1}
        icon={<AlertIcon className="size-6" />}
        actions={<ButtonLink to="/">Ana sayfaya dön</ButtonLink>}
      >
        <p>
          {user ? `“${user.displayName}” hesabının` : 'Hesabınızın'} bu sayfayı görüntüleme yetkisi yok.
          Başka bir hesapla girmek için önce çıkış yapın.
        </p>
      </MessagePanel>
    </main>
  );
}
