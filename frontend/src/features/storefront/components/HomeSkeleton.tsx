import { Skeleton } from '../../../shared/components/Skeleton';

/** The featured campaign and one row of cards, as high as with typical content. */
export function HomeSkeleton({ hasFeatured }: { hasFeatured: boolean }) {
  return (
    <div className="flex flex-col gap-4 md:gap-5">
      {hasFeatured && <FeaturedSkeleton />}
      <div className="grid grid-cols-1 gap-4 md:grid-cols-2 md:gap-5">
        {[0, 1].map((card) => (
          <div key={card} className="rounded-panel bg-surface p-5 shadow-card md:p-6">
            <Skeleton className="h-6 w-3/5" />
            <Skeleton className="mt-2.5 h-5 w-2/5" />
            <div className="mt-5 flex flex-col gap-element">
              {[0, 1, 2].map((offer) => (
                <div key={offer} className="flex items-center gap-element max-md:nth-3:hidden">
                  <Skeleton className="size-14 rounded-17" />
                  <div className="flex-1">
                    <Skeleton className="h-4 w-3/4" />
                    <Skeleton className="mt-2 h-4 w-1/3" />
                  </div>
                </div>
              ))}
            </div>
            <Skeleton className="mt-5 h-4.5 w-full" />
          </div>
        ))}
      </div>
    </div>
  );
}

function FeaturedSkeleton() {
  return (
    <div className="grid grid-cols-1 gap-8 rounded-panel bg-inverse p-5 shadow-card sm:p-8 lg:grid-cols-2 lg:items-center lg:gap-10 lg:p-10">
      <div>
        <Skeleton isInverse className="h-6 w-28 rounded-pill" />
        <Skeleton isInverse className="mt-4 h-17 w-4/5 md:h-11" />
        <Skeleton isInverse className="mt-6 h-4.5 w-40" />
        <Skeleton isInverse className="mt-3 h-20 w-full rounded-17 md:w-52 lg:w-64" />
        <Skeleton isInverse className="mt-4 h-4.5 w-48" />
        <Skeleton isInverse className="mt-7 h-11 w-full rounded-pill sm:w-52" />
      </div>
      <div>
        <div className="grid grid-cols-1 gap-element sm:grid-cols-3">
          {[0, 1, 2].map((offer) => (
            <Skeleton
              key={offer}
              isInverse
              className="h-26.5 rounded-20 max-sm:nth-3:hidden sm:h-57"
            />
          ))}
        </div>
        <Skeleton isInverse className="mt-4 ml-auto h-4.5 w-32 max-sm:mx-auto" />
      </div>
    </div>
  );
}
