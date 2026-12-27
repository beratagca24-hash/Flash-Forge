import { useIsFetching, useQueryClient } from '@tanstack/react-query';

import { Button } from '../../../shared/components/Button';
import type { ListDefinition } from '../api/adminList';
import { invalidateRecords } from '../api/operations';

/** For lists whose records change by themselves, a moment after what the user did. */
export function RefreshButton({ definition }: { definition: ListDefinition }) {
  const queryClient = useQueryClient();
  const isRefreshing = useIsFetching({ queryKey: definition.queryKey }) > 0;
  return (
    <Button
      variant="secondary"
      size="sm"
      className="max-md:min-h-11"
      aria-disabled={isRefreshing}
      onClick={() => {
        if (!isRefreshing) {
          invalidateRecords(queryClient);
        }
      }}
    >
      {isRefreshing ? 'Yenileniyor…' : 'Listeyi yenile'}
    </Button>
  );
}
