/** The beginning of an ID, for tables. The whole one is in the details of the row. */
export function ShortId({ id }: { id: string }) {
  return (
    <span title={id} className="font-mono whitespace-nowrap">
      {id.slice(0, 8)}…
    </span>
  );
}

/** A whole ID; one click selects it for copying. */
export function FullId({ id }: { id: string }) {
  return <span className="font-mono wrap-anywhere select-all">{id}</span>;
}
