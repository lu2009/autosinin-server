import { useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';

export interface DropdownItem {
  key: string;
  label: string;
  icon?: ReactNode;
  active?: boolean;
  danger?: boolean;
  dividerBefore?: boolean;
  disabled?: boolean;
  onSelect: () => void;
}

interface DropdownMenuProps {
  trigger: ReactNode;
  ariaLabel: string;
  items: DropdownItem[];
  align?: 'left' | 'right';
  triggerClassName?: string;
}

export function DropdownMenu({
  trigger,
  ariaLabel,
  items,
  align = 'right',
  triggerClassName,
}: DropdownMenuProps) {
  const [open, setOpen] = useState(false);
  const [pos, setPos] = useState<{ top: number; left: number } | null>(null);
  const triggerRef = useRef<HTMLButtonElement | null>(null);
  const menuRef = useRef<HTMLDivElement | null>(null);

  useLayoutEffect(() => {
    if (!open || !triggerRef.current) return;

    const updatePosition = () => {
      const btn = triggerRef.current;
      if (!btn) return;
      const rect = btn.getBoundingClientRect();
      const menuWidth = menuRef.current?.offsetWidth ?? 232;
      const menuHeight = menuRef.current?.offsetHeight ?? 240;
      const pad = 12;

      let left = align === 'right' ? rect.right - menuWidth : rect.left;
      left = Math.max(pad, Math.min(left, window.innerWidth - menuWidth - pad));

      let top = rect.bottom + 6;
      if (top + menuHeight > window.innerHeight - pad && rect.top - menuHeight - 6 >= pad) {
        top = rect.top - menuHeight - 6;
      }

      setPos({ top, left });
    };

    updatePosition();
    window.addEventListener('resize', updatePosition);
    window.addEventListener('scroll', updatePosition, true);
    return () => {
      window.removeEventListener('resize', updatePosition);
      window.removeEventListener('scroll', updatePosition, true);
    };
  }, [open, align]);

  useEffect(() => {
    if (!open) return;
    const onDown = (e: PointerEvent) => {
      const target = e.target as Node;
      if (
        triggerRef.current &&
        !triggerRef.current.contains(target) &&
        menuRef.current &&
        !menuRef.current.contains(target)
      ) {
        setOpen(false);
      }
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setOpen(false);
    };
    window.addEventListener('pointerdown', onDown);
    window.addEventListener('keydown', onKey);
    return () => {
      window.removeEventListener('pointerdown', onDown);
      window.removeEventListener('keydown', onKey);
    };
  }, [open]);

  return (
    <>
      <button
        ref={triggerRef}
        type="button"
        aria-label={ariaLabel}
        aria-expanded={open}
        aria-haspopup="menu"
        onClick={() => setOpen((v) => !v)}
        className={
          triggerClassName ??
          'inline-flex h-[34px] w-[34px] items-center justify-center rounded-[9px] border border-[var(--line-subtle)] bg-[var(--bg-surface)] text-[var(--label-secondary)] transition-colors hover:bg-[var(--bg-hover)] hover:text-[var(--label-primary)]'
        }
      >
        {trigger}
      </button>

      {open &&
        createPortal(
          <div
            ref={menuRef}
            role="menu"
            className="ui-sheet-panel animate-sheet-in fixed z-[70] min-w-[232px] overflow-hidden rounded-[16px] border border-[var(--line-subtle)] p-1.5"
            style={{
              top: pos ? `${pos.top}px` : '-9999px',
              left: pos ? `${pos.left}px` : '-9999px',
              visibility: pos ? 'visible' : 'hidden',
            }}
          >
            {items.map((item) => (
              <div key={item.key}>
                {item.dividerBefore && <div className="my-1.5 h-px bg-[var(--line-subtle)]" />}
                <button
                  type="button"
                  role="menuitem"
                  disabled={item.disabled}
                  onClick={() => {
                    setOpen(false);
                    item.onSelect();
                  }}
                  className={`flex w-full items-center gap-2.5 rounded-[9px] px-3 py-2.5 text-left text-[14px] leading-5 transition-colors ${
                    item.danger
                      ? 'text-[var(--tint-red-text)] hover:bg-[var(--tint-red-soft)]'
                      : item.active
                        ? 'bg-[var(--tint-blue-soft)] font-medium text-[var(--tint-blue)]'
                        : 'text-[var(--label-primary)] hover:bg-[var(--bg-hover)]'
                  }`}
                >
                  {item.icon && <span className="shrink-0 opacity-85">{item.icon}</span>}
                  <span className="min-w-0 flex-1 truncate">{item.label}</span>
                  {item.active && (
                    <span className="h-2 w-2 shrink-0 rounded-full bg-[var(--tint-blue)]" />
                  )}
                </button>
              </div>
            ))}
          </div>,
          document.body,
        )}
    </>
  );
}
