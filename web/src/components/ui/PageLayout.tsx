import type { ReactNode } from 'react';

interface PageLayoutProps {
  header?: ReactNode;
  children: ReactNode;
  footer?: ReactNode;
  headerClassName?: string;
}

export function PageLayout({
  header,
  children,
  footer,
  headerClassName = '',
}: PageLayoutProps) {
  return (
    <section className="ui-scroll min-w-0 flex-1 overflow-y-auto">
      {header && (
        <header className="ui-vibrancy sticky top-0 z-20 border-b border-[var(--line-subtle)] pt-[env(safe-area-inset-top)]">
          <div className={`mx-auto max-w-5xl px-4 py-3 sm:px-8 ${headerClassName}`}>
            {header}
          </div>
        </header>
      )}
      <main className="mx-auto max-w-5xl space-y-5 px-4 pt-5 pb-28 sm:space-y-6 sm:px-8 sm:pt-6 md:pb-32">
        {children}
      </main>
      {footer}
    </section>
  );
}
