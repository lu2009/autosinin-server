export function DetailSkeleton() {
  return (
    <section className="flex-1 overflow-y-auto">
      <div className="border-b border-[var(--line-subtle)] bg-[var(--bg-vibrancy)] px-5 py-4 sm:px-8">
        <div className="mx-auto flex max-w-5xl items-center justify-between gap-4">
          <div className="flex items-center gap-3">
            <div className="h-10 w-10 animate-pulse rounded-full bg-[var(--bg-sunken)]" />
            <div className="space-y-2">
              <div className="h-4 w-32 animate-pulse rounded bg-[var(--bg-sunken)]" />
              <div className="h-3 w-48 animate-pulse rounded bg-[var(--bg-sunken)]" />
            </div>
          </div>
          <div className="h-8 w-24 animate-pulse rounded-[9px] bg-[var(--bg-sunken)]" />
        </div>
      </div>

      <div className="mx-auto max-w-5xl space-y-6 px-5 py-6 sm:px-8">
        <div className="ui-surface h-28 animate-pulse bg-[var(--bg-surface)] p-5" />
        <div className="ui-surface space-y-3 p-5">
          {[1, 2, 3, 4].map((i) => (
            <div key={i} className="h-10 animate-pulse rounded-[10px] bg-[var(--bg-sunken)]" />
          ))}
        </div>
      </div>
    </section>
  );
}
