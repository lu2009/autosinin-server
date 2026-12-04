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
        className={`animate-backdrop-in fixed inset-0 ${zIndexClass} flex items-center justify-center bg-black/35 p-4`}
        onClick={onClose}
        role="dialog"
        aria-modal="true"
      >
        <div
          className={`animate-sheet-in flex max-h-[88vh] w-full ${widthClass ?? 'max-w-[420px]'} flex-col overflow-hidden rounded-[20px] border border-[var(--line-subtle)] bg-[var(--bg-elevated)]`}
          style={{ boxShadow: 'var(--shadow-sheet)' }}
          onClick={(e) => e.stopPropagation()}
        >
          <div className="flex items-center justify-between gap-3 border-b border-[var(--line-subtle)] px-5 py-4">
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
                className="grid h-8 w-8 place-items-center rounded-full bg-[var(--bg-sunken)] text-[var(--label-secondary)] transition-colors hover:text-[var(--label-primary)]"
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
      className={`animate-backdrop-in fixed inset-0 ${zIndexClass} flex justify-end bg-black/30`}
      onClick={onClose}
      role="dialog"
      aria-modal="true"
    >
      <div
        className={`animate-drawer-in flex h-full w-full ${widthClass ?? 'max-w-[520px]'} flex-col border-l border-[var(--line-subtle)] bg-[var(--bg-elevated)]`}
        style={{ boxShadow: 'var(--shadow-sheet)' }}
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
              className="grid h-8 w-8 place-items-center rounded-full bg-[var(--bg-sunken)] text-[var(--label-secondary)] transition-colors hover:text-[var(--label-primary)]"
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
