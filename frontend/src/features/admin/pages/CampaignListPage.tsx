import { ButtonLink } from '../../../shared/components/Button';
import { DateTime } from '../../../shared/components/DateTime';
import { PlusIcon } from '../../../shared/components/icons';
import { PageHeading } from '../../../shared/components/PageHeading';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { ALL_CAMPAIGNS, type ListedCampaign } from '../api/campaigns';
import { CAMPAIGN_STATUSES } from '../api/statuses';
import { AdminList } from '../components/AdminList';
import type { Column } from '../components/DataTable';
import { StatusBadge } from '../components/StatusBadge';

const COLUMNS: Column<ListedCampaign>[] = [
  {
    header: 'Kampanya',
    cell: ({ name }) => <span className="font-semibold wrap-anywhere">{name}</span>,
    sortField: 'name',
  },
  {
    header: 'Durum',
    cell: ({ effectiveStatus }) => <StatusBadge look={CAMPAIGN_STATUSES[effectiveStatus]} />,
    isStatus: true,
  },
  {
    header: 'Başlangıç',
    cell: ({ startsAt }) => <DateTime instant={startsAt} isShort />,
    sortField: 'startsAt',
  },
  {
    header: 'Bitiş',
    cell: ({ endsAt }) => <DateTime instant={endsAt} isShort />,
    sortField: 'endsAt',
  },
  {
    header: 'Oluşturulma',
    cell: ({ createdAt }) => <DateTime instant={createdAt} isShort />,
    sortField: 'createdAt',
    isSecondary: true,
  },
];

export function CampaignListPage() {
  useDocumentTitle('Kampanyalar');
  return (
    <>
      <PageHeading
        action={
          <ButtonLink to="/admin/campaigns/new">
            <PlusIcon />
            Yeni kampanya
          </ButtonLink>
        }
      >
        Kampanyalar
      </PageHeading>
      <AdminList
        definition={ALL_CAMPAIGNS}
        noun="kampanya"
        title="Kampanyalar"
        empty={{
          title: 'Henüz kampanya yok',
          text: 'Kampanya taslak olarak açılır; ürün ekleyip yayınlayınca müşteriler görür.',
          action: (
            <ButtonLink to="/admin/campaigns/new" variant="secondary">
              Kampanya oluştur
            </ButtonLink>
          ),
        }}
        columns={COLUMNS}
        rowKey={({ id }) => id}
        rowName={({ name }) => name}
        action={({ id, name }) => (
          <ButtonLink
            to={`/admin/campaigns/${id}`}
            variant="secondary"
            size="sm"
            aria-label={`Yönet: ${name}`}
            className="max-md:min-h-11 max-md:flex-1"
          >
            Yönet
          </ButtonLink>
        )}
      />
    </>
  );
}
