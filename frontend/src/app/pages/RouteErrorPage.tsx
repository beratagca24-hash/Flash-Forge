import { ButtonLink } from '../../shared/components/Button';
import { AlertIcon } from '../../shared/components/icons';
import { MessagePanel } from '../../shared/components/MessagePanel';
import { useDocumentTitle } from '../../shared/hooks/useDocumentTitle';
import { homeLabel } from './homeLabel';

/** Shown when a route fails to load or render. Error details are deliberately not displayed. */
export function RouteErrorPage({ homeTo }: { homeTo: string }) {
  useDocumentTitle('Bir sorun oluştu');

  return (
    <MessagePanel
      role="alert"
      title="Bir sorun oluştu"
      headingLevel={1}
      icon={<AlertIcon className="size-6" />}
      actions={
        // A full page load, so that the application also recovers from a broken client state.
        <ButtonLink to={homeTo} reloadDocument>
          {homeLabel(homeTo)}
        </ButtonLink>
      }
    >
      <p>Sayfa görüntülenemedi. Aşağıdaki bağlantıdan devam edebilirsiniz.</p>
    </MessagePanel>
  );
}
