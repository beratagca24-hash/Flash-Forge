import { useSearchParams } from 'react-router';

import { listAddress, type ListDefinition, readList } from '../api/adminList';
import { ViewTabs } from './ViewTabs';

export interface FilterView {
  label: string;
  filters: Record<string, string>;
}

interface FilterTabsProps {
  label: string;
  definition: ListDefinition;
  /** The screen of the list. */
  path: string;
  views: readonly FilterView[];
}

/** Views of a list that differ in their filters. None is current while other filters are set. */
export function FilterTabs({ label, definition, path, views }: FilterTabsProps) {
  const [params] = useSearchParams();
  const { filters } = readList(definition, params);
  return (
    <ViewTabs
      label={label}
      views={views.map((view) => ({
        to: Object.keys(view.filters).length === 0 ? path : listAddress(path, view.filters),
        label: view.label,
        isCurrent: isSame(filters, view.filters),
      }))}
    />
  );
}

function isSame(a: Record<string, string>, b: Record<string, string>): boolean {
  const names = Object.keys(a);
  return names.length === Object.keys(b).length && names.every((name) => a[name] === b[name]);
}
