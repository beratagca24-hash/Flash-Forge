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
    cell: ({ name, effectiveStatus, startsAt }) => (
      <>
        <span className="font-semibold wrap-anywhere">{name}</span>
        {/* Where the column of the start has no room, it is shown where it matters. */}
        {effectiveStatus === 'SCHEDULED' && (
          <span className="mt-1 block text-body-sm text-content-muted xl:hidden">
            Başlangıç: <DateTime instant={startsAt} isShort />
          </span>
        )}
      </>
    ),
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
    isSecondary: true,
  },
  {
    // Also of an ended campaign: it may have been ended earlier, and the API does not tell when.
    header: 'Planlanan bitiş',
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
        action={({ id, name, status }) => (
          <ButtonLink
            to={`/admin/campaigns/${id}`}
            state={{ isDraft: status === 'DRAFT' }}
            variant="secondary"
            size="sm"
            aria-label={`Yönet: ${name}`}
            className="max-md:min-h-11"
          >
            Yönet
          </ButtonLink>
        )}
      />
    </>
  );
}
