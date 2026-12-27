import { useQueries } from '@tanstack/react-query';
import { type SubmitEvent, useState } from 'react';
import { useNavigate } from 'react-router';

import { hasErrorCode } from '../../../shared/api/errors';
import { Button, ButtonLink, TextLink } from '../../../shared/components/Button';
import { DateTime } from '../../../shared/components/DateTime';
import { ErrorText } from '../../../shared/components/ErrorText';
import { TextField } from '../../../shared/components/fields';
import { PlusIcon } from '../../../shared/components/icons';
import { PageHeading } from '../../../shared/components/PageHeading';
import { Skeleton } from '../../../shared/components/Skeleton';
import { useDocumentTitle } from '../../../shared/hooks/useDocumentTitle';
import { isUuid } from '../../../shared/lib/uuid';
import type { Campaign } from '../../storefront/api/campaigns';
import { ACTIVE_CAMPAIGNS, adminCampaignQuery, readRecentCampaigns } from '../api/campaigns';
import { CAMPAIGN_STATUSES } from '../api/statuses';
import { AdminList } from '../components/AdminList';
import type { Column } from '../components/DataTable';
import { readForm } from '../components/forms';
import { ShortId } from '../components/RecordId';
import { StatusBadge } from '../components/StatusBadge';

export function CampaignListPage() {
  useDocumentTitle('Kampanyalar');
  return (
    <>
      <PageHeading
        intro="Sistem taslak, yaklaşan ve bitmiş kampanyaları listelemez. Burada aktif kampanyalar ve bu tarayıcıda son açtıklarınız görünür; diğerlerini en altta kimliğiyle açın."
        action={
          <ButtonLink to="/admin/campaigns/new">
            <PlusIcon />
            Yeni kampanya
          </ButtonLink>
        }
      >
        Kampanyalar
      </PageHeading>
      <section aria-label="Aktif kampanyalar">
        <AdminList
          definition={ACTIVE_CAMPAIGNS}
          noun="aktif kampanya"
          title="Aktif kampanyalar"
          empty={{
            title: 'Şu anda aktif kampanya yok',
            text: 'Yayınlanan bir kampanya başlangıç zamanı gelince burada listelenir.',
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
      </section>
      <div className="mt-10 grid grid-cols-1 items-start gap-5 xl:grid-cols-2">
        <RecentCampaigns />
        <OpenById />
      </div>
    </>
  );
}

const COLUMNS: Column<Campaign>[] = [
  {
    header: 'Kampanya',
    cell: ({ name }) => <span className="font-semibold wrap-anywhere">{name}</span>,
    sortField: 'name',
  },
  { header: 'Satıştaki ürün', cell: ({ offers }) => offers.length, isNumeric: true },
  {
    header: 'Başlangıç',
    cell: ({ startsAt }) => <DateTime instant={startsAt} isShort />,
    sortField: 'startsAt',
    isSecondary: true,
  },
  {
    header: 'Bitiş',
    cell: ({ endsAt }) => <DateTime instant={endsAt} isShort />,
    sortField: 'endsAt',
  },
];

const PANEL = 'rounded-panel bg-surface p-4 shadow-card md:p-5';

function OpenById() {
  const navigate = useNavigate();
  const [error, setError] = useState<string>();

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    const campaignId = readForm(event)('campaignId');
    if (isUuid(campaignId)) {
      void navigate(`/admin/campaigns/${campaignId}`);
    } else {
      setError('Kimliğin tamamını girin (36 karakter).');
      event.currentTarget.querySelector('input')?.focus();
    }
  }

  return (
    <section aria-labelledby="open-heading" className={PANEL}>
      <h2 id="open-heading" className="text-heading font-semibold tracking-tight">
        Kimlikle aç
      </h2>
      <form noValidate onSubmit={handleSubmit} className="mt-3 flex items-start gap-3">
        <TextField
          label="Kampanya kimliği"
          name="campaignId"
          autoComplete="off"
          spellCheck={false}
          error={error}
          className="min-w-0 flex-1"
        />
        {/* As far down as the label of the field. */}
        <Button type="submit" variant="secondary" aria-label="Kampanyayı aç" className="mt-5.5">
          Aç
        </Button>
      </form>
    </section>
  );
}

function RecentCampaigns() {
  const [ids] = useState(readRecentCampaigns);
  const queries = useQueries({ queries: ids.map((id) => adminCampaignQuery(id)) });
  const recent = ids.flatMap((id, index) => {
    const query = queries[index];
    // Campaigns are never deleted; the ID is of another database, for example after a reset.
    return query === undefined || hasErrorCode(query.error, 'CAMPAIGN_NOT_FOUND')
      ? []
      : [{ id, query }];
  });

  return (
    <section aria-labelledby="recent-heading" className={PANEL}>
      <h2 id="recent-heading" className="text-heading font-semibold tracking-tight">
        Son açılanlar
      </h2>
      {recent.length === 0 ? (
        <p className="mt-3 leading-normal text-content-muted">
          Bu tarayıcıda henüz kampanya açmadınız.
        </p>
      ) : (
        <ul className="mt-2 divide-y divide-line">
          {recent.map(({ id, query: { data, isError, refetch } }) => (
            <li key={id} className="flex min-h-13 items-center justify-between gap-4 py-1">
              {data !== undefined ? (
                <>
                  <TextLink to={`/admin/campaigns/${id}`} className="min-w-0 wrap-anywhere">
                    {data.name}
                  </TextLink>
                  <StatusBadge look={CAMPAIGN_STATUSES[data.effectiveStatus]} />
                </>
              ) : isError ? (
                <>
                  <span className="min-w-0">
                    <ShortId id={id} />
                    <ErrorText>Yüklenemedi</ErrorText>
                  </span>
                  <Button variant="secondary" size="sm" onClick={() => void refetch()}>
                    Yeniden dene
                  </Button>
                </>
              ) : (
                <>
                  <span role="status" className="sr-only">
                    Kampanya yükleniyor…
                  </span>
                  <Skeleton className="h-4 w-2/3" />
                  <Skeleton className="h-6 w-16" />
                </>
              )}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
