import type { ReactNode } from 'react';

interface GroupedListProps {
  title?: string;
  subtitle?: string;
  trailing?: ReactNode;
  children: ReactNode;
  className?: string;
}

export function GroupedList({ title, subtitle, trailing, children, className = '' }: GroupedListProps) {
  return (
    <section className={className}>
      {(title || trailing) && (
        <div className="mb-2.5 flex items-end justify-between gap-3 px-1">
          <div className="min-w-0">
            {title && (
              <h2 className="text-[14px] font-semibold tracking-tight text-[var(--label-primary)]">
                {title}
              </h2>
            )}
            {subtitle && (
              <p className="mt-0.5 text-[12px] text-[var(--label-secondary)]">{subtitle}</p>
            )}
          </div>
          {trailing && <div className="shrink-0">{trailing}</div>}
        </div>
      )}
      <div className="ui-surface overflow-hidden divide-y divide-[var(--line-subtle)]">
        {children}
      </div>
    </section>
  );
}
