import type { ReactNode } from 'react';

interface IconProps {
  className?: string;
}

/** Decorative line icons on a 24px grid. The text next to an icon carries the meaning. */
function icon(shape: ReactNode) {
  return function Icon({ className = 'size-5' }: IconProps) {
    return (
      <svg
        aria-hidden="true"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        strokeWidth={1.75}
        strokeLinecap="round"
        strokeLinejoin="round"
        className={`shrink-0 ${className}`}
      >
        {shape}
      </svg>
    );
  };
}

export const SearchIcon = icon(
  <>
    <circle cx="11" cy="11" r="6.5" />
    <path d="m16 16 4 4" />
  </>,
);
export const ArrowRightIcon = icon(<path d="M5 12h14m-6-6 6 6-6 6" />);
export const ChevronLeftIcon = icon(<path d="m14.5 6-6 6 6 6" />);
export const ChevronRightIcon = icon(<path d="m9.5 6 6 6-6 6" />);
export const ChevronDownIcon = icon(<path d="m6 9.5 6 6 6-6" />);
export const ClockIcon = icon(
  <>
    <circle cx="12" cy="12" r="8" />
    <path d="M12 7.5V12l3 2" />
  </>,
);
export const AlertIcon = icon(
  <>
    <circle cx="12" cy="12" r="8" />
    <path d="M12 8v4.5m0 3v.01" />
  </>,
);
export const RefreshIcon = icon(<path d="M19 5v4.5h-4.5M18.6 9.5A7 7 0 1 0 19 13" />);
export const PersonIcon = icon(
  <>
    <circle cx="12" cy="8.5" r="3.5" />
    <path d="M5.5 19a6.5 6.5 0 0 1 13 0" />
  </>,
);
export const TagIcon = icon(
  <>
    <path d="M4.5 5.5v6l8 8 7-7-8-8h-6a1 1 0 0 0-1 1Z" />
    <path d="M8.5 8.5v.01" />
  </>,
);
export const LinkIcon = icon(
  <path d="M10 14a4 4 0 0 0 5.7 0l2.6-2.6a4 4 0 0 0-5.7-5.7l-.9.9M14 10a4 4 0 0 0-5.7 0l-2.6 2.6a4 4 0 0 0 5.7 5.7l.9-.9" />,
);
export const BoxIcon = icon(
  <path d="M12 3.5 4.5 7.5v9l7.5 4 7.5-4v-9L12 3.5Zm-7.5 4 7.5 4 7.5-4m-7.5 4v9" />,
);
