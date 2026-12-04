import { PageLayout } from './ui/PageLayout';

export function DetailSkeleton() {
  return (
    <PageLayout
      headerClassName="flex items-center justify-between gap-4"
      header={
        <>
          <div className="flex items-center gap-3">
            <div className="h-11 w-44 animate-pulse rounded-full bg-[var(--bg-sunken)]" />
          </div>
          <div className="h-9 w-9 animate-pulse rounded-full bg-[var(--bg-sunken)]" />
        </>
      }
    >
      <div className="ui-surface h-36 animate-pulse bg-[var(--bg-surface)] p-5" />
      <div className="ui-surface space-y-3 p-5">
        {[1, 2, 3, 4].map((i) => (
          <div key={i} className="h-11 animate-pulse rounded-[10px] bg-[var(--bg-sunken)]" />
        ))}
      </div>
    </PageLayout>
  );
}
