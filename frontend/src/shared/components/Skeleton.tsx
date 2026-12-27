interface SkeletonProps {
  /** Sets the size. */
  className: string;
  /** On the dark campaign panel. */
  isInverse?: boolean;
}

/** A block in the place of content that is still loading. */
export function Skeleton({ className, isInverse = false }: SkeletonProps) {
  return (
    <div
      aria-hidden="true"
      className={`rounded-8 motion-safe:animate-pulse ${isInverse ? 'bg-on-inverse/10' : 'bg-line'} ${className}`}
    />
  );
}
