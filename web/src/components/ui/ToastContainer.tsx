import { AlertTriangle, CheckCircle2, Info, X, XCircle } from 'lucide-react';

export type ToastTone = 'info' | 'success' | 'warning' | 'error';

export interface ToastItem {
  id: number;
  message: string;
  tone: ToastTone;
}

interface ToastContainerProps {
  items: ToastItem[];
  onDismiss: (id: number) => void;
}

const TONE_ICON = {
  info: Info,
  success: CheckCircle2,
  warning: AlertTriangle,
  error: XCircle,
};

const TONE_COLOR: Record<ToastTone, string> = {
  info: 'var(--tint-blue)',
  success: 'var(--tint-green-text)',
  warning: 'var(--tint-orange-text)',
  error: 'var(--tint-red-text)',
};

export function ToastContainer({ items, onDismiss }: ToastContainerProps) {
  if (items.length === 0) return null;

  return (
    <div className="pointer-events-none fixed right-4 bottom-4 z-[80] flex max-w-sm flex-col gap-2">
      {items.map((item) => {
        const Icon = TONE_ICON[item.tone];
        return (
          <div
            key={item.id}
            className="animate-sheet-in pointer-events-auto flex items-center gap-2.5 rounded-[14px] border border-[var(--line-strong)] bg-[var(--bg-elevated)] px-3.5 py-2.5 text-[13px] font-medium"
            style={{ boxShadow: 'var(--shadow-sheet)' }}
          >
            <Icon className="h-4 w-4 shrink-0" style={{ color: TONE_COLOR[item.tone] }} />
            <span className="min-w-0 flex-1 leading-snug text-[var(--label-primary)]">
              {item.message}
            </span>
            <button
              type="button"
              onClick={() => onDismiss(item.id)}
              className="rounded-full p-0.5 text-[var(--label-tertiary)] hover:text-[var(--label-primary)]"
              aria-label="关闭通知"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          </div>
        );
      })}
    </div>
  );
}
