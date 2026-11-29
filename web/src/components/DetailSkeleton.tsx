interface SkeletonProps {
  w: number | string;
  h: number;
  radius?: number;
  className?: string;
}

function Skeleton({ w, h, radius = 6, className = '' }: SkeletonProps) {
  return (
    <div
      className={`animate-pulse ${className}`}
      style={{ width: w, height: h, borderRadius: radius, backgroundColor: 'var(--apple-surface-secondary)' }}
    />
  );
}

export function DetailSkeleton() {
  return (
    <div className="flex h-full flex-1 flex-col overflow-hidden" aria-hidden="true">
      <header
        className="apple-vibrancy border-b px-5 py-4 lg:px-8"
        style={{ backgroundColor: 'var(--apple-header)', borderColor: 'var(--apple-separator)' }}
      >
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div className="flex items-center gap-3.5">
            <Skeleton w={44} h={44} radius={22} />
            <div className="space-y-2">
              <Skeleton w={112} h={16} />
              <Skeleton w={180} h={11} />
            </div>
          </div>
          <div className="flex items-center gap-2">
            <Skeleton w={92} h={32} radius={16} />
            <Skeleton w={104} h={32} radius={16} />
            <Skeleton w={96} h={32} radius={16} />
          </div>
        </div>
        <div className="mt-4">
          <Skeleton w={268} h={34} radius={12} />
        </div>
      </header>

      <main className="flex-1 overflow-hidden px-5 py-6 lg:px-8">
        <div className="mx-auto max-w-5xl space-y-6">
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-4">
            {[0, 1, 2, 3].map((i) => (
              <div key={i} className="apple-card p-4">
                <Skeleton w={72} h={11} />
                <div className="mt-2">
                  <Skeleton w={96} h={24} />
                </div>
              </div>
            ))}
          </div>
          <div className="apple-card space-y-3 p-5">
            {[0, 1, 2, 3, 4].map((i) => (
              <div key={i} className="flex items-center justify-between gap-4">
                <Skeleton w={`${52 + ((i * 13) % 28)}%`} h={13} />
                <Skeleton w={64} h={13} />
              </div>
            ))}
          </div>
        </div>
      </main>
    </div>
  );
}
