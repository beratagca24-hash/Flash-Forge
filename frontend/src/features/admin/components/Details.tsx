import { Fragment, type ReactNode } from 'react';

import { TextLink } from '../../../shared/components/Button';

export interface DetailItem {
  label: string;
  /** Null and undefined: the record has no such value, and the item is left out. */
  value: ReactNode;
  /** Needs the whole width, such as a text of an error. */
  isWide?: boolean;
  /** A whole ID: two of them fit side by side only from lg on. */
  isId?: boolean;
}

interface DetailsProps {
  /** What the state of the record means, above everything else. */
  note?: ReactNode;
  items: DetailItem[];
  links?: { to: string; label: string }[];
}

/** All values of a record with its related records, below its row. */
export function Details({ note, items, links = [] }: DetailsProps) {
  return (
    <>
      {note}
      <DetailList items={items} />
      {links.length > 0 && (
        <ul aria-label="İlgili kayıtlar" className="mt-2 flex flex-wrap gap-x-6">
          {links.map(({ to, label }) => (
            <li key={to}>
              <TextLink to={to}>{label}</TextLink>
            </li>
          ))}
        </ul>
      )}
    </>
  );
}

/** The facts of a record that is a page of its own. */
export function FactsPanel({ items, children }: { items: DetailItem[]; children?: ReactNode }) {
  return (
    <div className="mb-6 max-w-160 rounded-panel bg-surface p-4 shadow-card md:p-6">
      <DetailList items={items} />
      {children}
    </div>
  );
}

interface StateNoteProps {
  children: ReactNode;
  /** What can be done about it. It is here because the values below tell whether that makes sense. */
  action?: ReactNode;
}

/** Explains a state that needs attention, for Details. */
export function StateNote({ children, action }: StateNoteProps) {
  return (
    <div className="mb-4 flex flex-col gap-3 rounded-control bg-canvas px-4 py-3 md:flex-row md:items-center md:justify-between md:gap-6">
      <p className="max-w-prose leading-normal">{children}</p>
      {action !== undefined && <div className="flex shrink-0 flex-col gap-2">{action}</div>}
    </div>
  );
}

export function DetailList({ items }: { items: DetailItem[] }) {
  return (
    <dl className="grid grid-cols-2 gap-x-4 gap-y-3 md:gap-x-8 xl:grid-cols-3">
      {items.map(({ label, value, isWide = false, isId = false }) =>
        value === null || value === undefined ? (
          <Fragment key={label} />
        ) : (
          <div
            key={label}
            className={`min-w-0 ${isWide ? 'col-span-full' : isId ? 'max-lg:col-span-full' : ''}`}
          >
            <dt className="text-body-sm text-content-muted">{label}</dt>
            <dd className="mt-0.5 wrap-anywhere">{value}</dd>
          </div>
        ),
      )}
    </dl>
  );
}
