import { TextLink } from './Button';
import { ChevronRightIcon } from './icons';

interface BreadcrumbProps {
  parent: { to: string; label: string };
  /** The name of this page; left out while it is loading and when there is none. */
  current?: string | undefined;
}

export function Breadcrumb({ parent, current }: BreadcrumbProps) {
  return (
    // The links are higher than their text; the margins make up for it.
    <nav aria-label="İçerik yolu" className="-mt-3 mb-5 text-body">
      <ol className="flex items-center gap-1.5">
        <li>
          <TextLink to={parent.to}>{parent.label}</TextLink>
        </li>
        {current !== undefined && (
          <li className="flex min-w-0 items-center gap-1.5 text-content-muted">
            <ChevronRightIcon className="size-4" />
            <span aria-current="page" className="truncate">
              {current}
            </span>
          </li>
        )}
      </ol>
    </nav>
  );
}
