import { ButtonLink } from '../../shared/components/Button';
import { MessagePanel } from '../../shared/components/MessagePanel';
import { SearchIcon } from '../../shared/components/icons';
import { useDocumentTitle } from '../../shared/hooks/useDocumentTitle';
import { homeLabel } from './homeLabel';

export function NotFoundPage({ homeTo }: { homeTo: string }) {
  useDocumentTitle('Sayfa bulunamadı');

  return (
    <MessagePanel
      title="Sayfa bulunamadı"
      headingLevel={1}
      icon={<SearchIcon className="size-6" />}
      actions={<ButtonLink to={homeTo}>{homeLabel(homeTo)}</ButtonLink>}
    >
      <p>Aradığınız sayfa yok veya taşınmış olabilir.</p>
    </MessagePanel>
  );
}
