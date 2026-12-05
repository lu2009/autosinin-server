import { useEffect, type ReactNode } from 'react';
import { X } from 'lucide-react';

interface SheetProps {
  open: boolean;
  title: string;
  subtitle?: string;
  variant?: 'drawer' | 'modal';
  widthClass?: string;
  zIndexClass?: string;
  onClose: () => void;
  headerActions?: ReactNode;
  children: ReactNode;
}

export function Sheet({
  open,
  title,
  subtitle,
  variant = 'drawer',
  widthClass,
  zIndexClass = 'z-50',
  onClose,
  headerActions,
  children,
}: SheetProps) {
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open, onClose]);

  if (!open) return null;

  if (variant === 'modal') {
    return (
      <div
        className={`animate-backdrop-in fixed inset-0 ${zIndexClass} flex items-end justify-center bg-[var(--bg-scrim)] p-0 sm:items-center sm:p-4`}
        onClick={onClose}
        role="dialog"
        aria-modal="true"
      >
        <div
          className={`ui-sheet-panel animate-modal-in flex max-h-[calc(100dvh-max(24px,env(safe-area-inset-top))-12px)] w-full ${widthClass ?? 'sm:max-w-[440px]'} flex-col overflow-hidden rounded-t-[24px] border border-[var(--line-subtle)] pb-[env(safe-area-inset-bottom)] sm:max-h-[88vh] sm:rounded-[22px] sm:pb-0`}
          onClick={(e) => e.stopPropagation()}
        >
          <div className="flex justify-center pt-2.5 pb-1 sm:hidden" aria-hidden="true">
            <span className="h-1 w-9 rounded-full bg-[var(--line-strong)]" />
          </div>
          <div className="flex items-center justify-between gap-3 border-b border-[var(--line-subtle)] px-5 py-3.5 sm:py-4">
            <div className="min-w-0">
              <h2 className="truncate text-[16px] font-semibold tracking-tight text-[var(--label-primary)]">
                {title}
              </h2>
              {subtitle && (
                <p className="mt-0.5 truncate text-[12px] text-[var(--label-secondary)]">{subtitle}</p>
              )}
            </div>
            <div className="flex shrink-0 items-center gap-2">
              {headerActions}
              <button
                type="button"
                onClick={onClose}
                className="grid h-8 w-8 place-items-center rounded-full bg-[var(--bg-sunken)] text-[var(--label-secondary)] transition-all hover:bg-[var(--bg-hover)] hover:text-[var(--label-primary)] active:scale-95"
                aria-label="关闭"
              >
                <X className="h-4 w-4" />
              </button>
            </div>
          </div>
          {children}
        </div>
      </div>
    );
  }

  return (
    <div
      className={`animate-backdrop-in fixed inset-0 ${zIndexClass} flex justify-end bg-[var(--bg-scrim)] md:p-3`}
      onClick={onClose}
      role="dialog"
      aria-modal="true"
    >
      <div
        className={`ui-sheet-panel animate-drawer-in flex h-full w-full ${widthClass ?? 'max-w-[520px]'} flex-col overflow-hidden border-l border-[var(--line-subtle)] pt-[env(safe-area-inset-top)] pb-[env(safe-area-inset-bottom)] md:rounded-[22px] md:border md:pt-0 md:pb-0`}
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between gap-3 border-b border-[var(--line-subtle)] px-5 py-4">
          <div className="min-w-0">
            <h2 className="truncate text-[17px] font-semibold tracking-tight text-[var(--label-primary)]">
              {title}
            </h2>
            {subtitle && (
              <p className="mt-0.5 truncate text-[12px] text-[var(--label-secondary)]">{subtitle}</p>
            )}
          </div>
          <div className="flex shrink-0 items-center gap-2">
            {headerActions}
            <button
              type="button"
              onClick={onClose}
              className="grid h-8 w-8 place-items-center rounded-full bg-[var(--bg-sunken)] text-[var(--label-secondary)] transition-all hover:bg-[var(--bg-hover)] hover:text-[var(--label-primary)] active:scale-95"
              aria-label="关闭"
            >
              <X className="h-4 w-4" />
            </button>
          </div>
        </div>
        {children}
      </div>
    </div>
  );
}
