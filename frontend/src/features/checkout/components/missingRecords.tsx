import { ButtonLink } from '../../../shared/components/Button';
import { SearchIcon } from '../../../shared/components/icons';
import { MessagePanel } from '../../../shared/components/MessagePanel';

/** The API gives the same answer for a record that does not exist and for one of another customer. */
export function RecordNotFound({ kind }: { kind: 'Rezervasyon' | 'Sipariş' }) {
  return (
    <MessagePanel
      title={`${kind} bulunamadı`}
      headingLevel={1}
      icon={<SearchIcon className="size-6" />}
      actions={
        kind === 'Sipariş' ? (
          <ButtonLink to="/orders">Siparişlerime git</ButtonLink>
        ) : (
          <ButtonLink to="/">Aktif kampanyalara göz at</ButtonLink>
        )
      }
    >
      <p>
        Bağlantı hatalı olabilir veya kayıt başka bir hesaba ait olabilir.{' '}
        {kind === 'Sipariş' ? 'Siparişi veren' : 'Rezervasyonu yapan'} hesapla giriş yaptığınızdan
        emin olun.
      </p>
    </MessagePanel>
  );
}
