import { Breadcrumb } from '../../../shared/components/Breadcrumb';
import { ButtonLink } from '../../../shared/components/Button';
import { ClockIcon, LinkIcon } from '../../../shared/components/icons';
import { MessagePanel } from '../../../shared/components/MessagePanel';

/** The lists above the detail pages, for the breadcrumb. */
export const CAMPAIGNS = { to: '/', label: 'Kampanyalar' };
export const PRODUCTS = { to: '/products', label: 'Ürünler' };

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

const KINDS = { campaign: 'Kampanya', product: 'Ürün', reservation: 'Rezervasyon', order: 'Sipariş' };

/** The address holds something that cannot be the ID of a record. */
export function InvalidLink({ kind }: { kind: keyof typeof KINDS }) {
  const parent = kind === 'product' ? PRODUCTS : CAMPAIGNS;
  return (
    <>
      <Breadcrumb parent={parent} />
      <MessagePanel
        title={`${KINDS[kind]} bağlantısı geçersiz`}
        headingLevel={1}
        icon={<LinkIcon className="size-6" />}
        actions={
          <ButtonLink to={parent.to}>
            {kind === 'product' ? 'Ürünlere göz at' : 'Aktif kampanyalara göz at'}
          </ButtonLink>
        }
      >
        <p>Bağlantı eksik veya hatalı kopyalanmış olabilir. Adresi kontrol edin.</p>
      </MessagePanel>
    </>
  );
}
