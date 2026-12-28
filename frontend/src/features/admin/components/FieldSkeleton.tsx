import { Skeleton } from '../../../shared/components/Skeleton';

interface FieldSkeletonProps {
  /** The height of the input. */
  className?: string;
  hasHint?: boolean;
}

/** A loading form field: label, input and the line below it. */
export function FieldSkeleton({ className = 'h-11', hasHint = false }: FieldSkeletonProps) {
  return (
    <div>
      <Skeleton className="h-5 w-24" />
      <Skeleton className={`mt-1.5 ${className}`} />
      {hasHint && <Skeleton className="mt-1.5 h-4 w-4/5" />}
    </div>
  );
}
