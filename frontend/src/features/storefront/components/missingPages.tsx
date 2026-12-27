import { ApiError, type KnownApiErrorCode } from '../../../shared/api/errors';
import { Breadcrumb } from '../../../shared/components/Breadcrumb';
import { ButtonLink } from '../../../shared/components/Button';
import { ClockIcon, LinkIcon } from '../../../shared/components/icons';
import { MessagePanel } from '../../../shared/components/MessagePanel';

/** The lists above the detail pages, for the breadcrumb. */
export const CAMPAIGNS = { to: '/', label: 'Kampanyalar' };
export const PRODUCTS = { to: '/products', label: 'Ürünler' };

export function hasCode(error: Error, code: KnownApiErrorCode): boolean {
  return error instanceof ApiError && error.code === code;
}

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

/** The address holds something that cannot be the ID of a record. */
export function InvalidLink({ kind }: { kind: 'campaign' | 'product' }) {
  const isCampaign = kind === 'campaign';
  return (
    <>
      <Breadcrumb parent={isCampaign ? CAMPAIGNS : PRODUCTS} />
      <MessagePanel
        title={isCampaign ? 'Kampanya bağlantısı geçersiz' : 'Ürün bağlantısı geçersiz'}
        headingLevel={1}
        icon={<LinkIcon className="size-6" />}
        actions={
          <ButtonLink to={isCampaign ? CAMPAIGNS.to : PRODUCTS.to}>
            {isCampaign ? 'Aktif kampanyalara göz at' : 'Ürünlere göz at'}
          </ButtonLink>
        }
      >
        <p>Bağlantı eksik veya hatalı kopyalanmış olabilir. Adresi kontrol edin.</p>
      </MessagePanel>
    </>
  );
}
