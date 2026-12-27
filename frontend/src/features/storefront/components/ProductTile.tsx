import type { ReactNode } from 'react';

/** Smaller than the price next to the tile: name and price come first, not the placeholder. */
const INITIALS = {
  sm: 'size-9 rounded-11 text-body-sm',
  md: 'size-12 rounded-17 text-body-lg',
  lg: 'size-16 rounded-20 text-heading',
};

interface ProductTileProps {
  name: string;
  /** Of the initials. */
  size: keyof typeof INITIALS;
  /** Sets the size and shape of the tile. */
  className: string;
  /** Says below the initials what the tile is, where there is room for it. */
  label?: string;
  /** In the corner of the tile, for example a discount. */
  badge?: ReactNode;
}

/**
 * Stands where a product image would be; the API has none. The initials of the name tell products
 * apart without pretending to be a photo. They repeat the name next to the tile, so they are hidden
 * from screen readers.
 */
export function ProductTile({ name, size, className, label, badge }: ProductTileProps) {
  return (
    <div
      className={`relative flex shrink-0 flex-col items-center justify-center gap-3 bg-canvas ${className}`}
    >
      <span
        aria-hidden="true"
        className={`grid place-items-center bg-surface font-semibold text-content-muted select-none ${INITIALS[size]}`}
      >
        {initials(name)}
      </span>
      {label !== undefined && <p className="text-body-sm text-content-muted">{label}</p>}
      {badge !== undefined && <div className="absolute top-2 left-2">{badge}</div>}
    </div>
  );
}

/** Of the first two words that start with a letter: "27 inç 4K Monitör" is "İM". */
function initials(name: string): string {
  const words = name.split(/\s+/).filter((word) => word !== '');
  const withLetter = words.filter((word) => /^\p{L}/u.test(word));
  return (withLetter.length > 0 ? withLetter : words)
    .slice(0, 2)
    .map((word) => String.fromCodePoint(word.codePointAt(0) ?? 0))
    .join('')
    .toLocaleUpperCase('tr-TR');
}
