import { Breadcrumb } from '../../../shared/components/Breadcrumb';
import { ButtonLink } from '../../../shared/components/Button';
import { ClockIcon, LinkIcon } from '../../../shared/components/icons';
import { MessagePanel } from '../../../shared/components/MessagePanel';

/** The lists above the detail pages, for the breadcrumb. */
export const CAMPAIGNS = { to: '/', label: 'Kampanyalar' };
export const PRODUCTS = { to: '/products', label: 'Ürünler' };
export const ORDERS = { to: '/orders', label: 'Siparişlerim' };

export function CampaignNotFound() {
  return (
    <MessagePanel
      title="Kampanya bulunamadı"
      headingLevel={1}
      icon={<ClockIcon className="size-6" />}
      actions={<ButtonLink to="/">Aktif kampanyalara göz at</ButtonLink>}
    >
      <p>Aradığınız kampanya yok veya henüz yayınlanmadı.</p>
    </MessagePanel>
  );
}

export function ProductNotFound() {
  return (
    <MessagePanel
      title="Ürün bulunamadı"
      headingLevel={1}
      actions={<ButtonLink to="/products">Ürünlere göz at</ButtonLink>}
    >
      <p>Aradığınız ürün yok veya artık satışta değil.</p>
    </MessagePanel>
  );
}

const TO_CAMPAIGNS = { parent: CAMPAIGNS, action: 'Aktif kampanyalara göz at' };
const KINDS = {
  campaign: { name: 'Kampanya', ...TO_CAMPAIGNS },
  product: { name: 'Ürün', parent: PRODUCTS, action: 'Ürünlere göz at' },
  reservation: { name: 'Rezervasyon', ...TO_CAMPAIGNS },
  order: { name: 'Sipariş', parent: ORDERS, action: 'Siparişlerime git' },
};

/** The address holds something that cannot be the ID of a record. */
export function InvalidLink({ kind }: { kind: keyof typeof KINDS }) {
  const { name, parent, action } = KINDS[kind];
  return (
    <>
      <Breadcrumb parent={parent} />
      <MessagePanel
        title={`${name} bağlantısı geçersiz`}
        headingLevel={1}
        icon={<LinkIcon className="size-6" />}
        actions={<ButtonLink to={parent.to}>{action}</ButtonLink>}
      >
        <p>Bağlantı eksik veya hatalı kopyalanmış olabilir. Adresi kontrol edin.</p>
      </MessagePanel>
    </>
  );
}
