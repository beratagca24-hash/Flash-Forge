import { Link } from 'react-router';

interface ViewTabsProps {
  /** For screen readers, for example "Ödeme görünümleri". */
  label: string;
  views: { to: string; label: string; isCurrent: boolean }[];
}

/** Views of one list that are opened often, each with an address of its own. */
export function ViewTabs({ label, views }: ViewTabsProps) {
  return (
    <nav aria-label={label} className="mb-6 border-b border-line">
      <ul className="flex gap-1 md:gap-2">
        {views.map((view) => (
          <li key={view.to}>
            <Link
              to={view.to}
              aria-current={view.isCurrent ? 'page' : undefined}
              className="-mb-px inline-flex min-h-11 items-center border-b-2 border-transparent px-2.5 text-content-muted -outline-offset-2 hover:text-content aria-[current=page]:border-accent aria-[current=page]:font-semibold aria-[current=page]:text-accent md:px-3"
            >
              {view.label}
            </Link>
          </li>
        ))}
      </ul>
    </nav>
  );
}
