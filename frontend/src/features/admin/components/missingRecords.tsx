import { Breadcrumb } from '../../../shared/components/Breadcrumb';
import { ButtonLink } from '../../../shared/components/Button';
import { LinkIcon, SearchIcon } from '../../../shared/components/icons';
import { MessagePanel } from '../../../shared/components/MessagePanel';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';

/** The lists above the pages of one record, for the breadcrumb. */
export const PRODUCTS = { to: '/admin/products', label: 'Ürünler' };
export const CAMPAIGNS = { to: '/admin/campaigns', label: 'Kampanyalar' };

const KINDS = {
  product: { parent: PRODUCTS, name: 'Ürün', back: 'Ürünlere dön' },
  campaign: { parent: CAMPAIGNS, name: 'Kampanya', back: 'Kampanyalara dön' },
};

export function RecordNotFound({ kind }: { kind: keyof typeof KINDS }) {
  const { parent, name, back } = KINDS[kind];
  return (
    <MessagePanel
      title={`${name} bulunamadı`}
      headingLevel={1}
      icon={<SearchIcon className="size-6" />}
      actions={<ButtonLink to={parent.to}>{back}</ButtonLink>}
    >
      <p>Bu kimlikle bir kayıt yok. Kimliği kontrol edin.</p>
    </MessagePanel>
  );
}

/** The address holds something that cannot be the ID of a record. */
export function InvalidRecordLink({ kind }: { kind: keyof typeof KINDS }) {
  const { parent, name, back } = KINDS[kind];
  useDocumentTitle(`${name} bağlantısı geçersiz`);
  return (
    <>
      <Breadcrumb parent={parent} />
      <MessagePanel
        title={`${name} bağlantısı geçersiz`}
        headingLevel={1}
        icon={<LinkIcon className="size-6" />}
        actions={<ButtonLink to={parent.to}>{back}</ButtonLink>}
      >
        <p>Bağlantı eksik veya hatalı kopyalanmış olabilir. Adresi kontrol edin.</p>
      </MessagePanel>
    </>
  );
}
