/** The name FlashForge with its mark. The mark is decoration; the name is text. */
export function Brand({ className = '' }: { className?: string }) {
  return (
    <span className={`inline-flex items-center gap-2 font-semibold tracking-tight ${className}`}>
      <svg aria-hidden="true" viewBox="0 0 24 24" className="size-[1.25em] shrink-0">
        <rect width="24" height="24" rx="7" className="fill-accent" />
        <path d="M13.5 4 6.5 13.5h4.7L10.5 20l7-9.5h-4.7L13.5 4Z" className="fill-on-accent" />
      </svg>
      FlashForge
    </span>
  );
}
