import type { ReactNode } from 'react';

export type BadgeTone = 'neutral' | 'accent' | 'success' | 'warning' | 'danger' | 'info';

interface BadgeProps {
  tone?: BadgeTone;
  children: ReactNode;
  icon?: ReactNode;
  className?: string;
}

const TONE_CLASSES: Record<BadgeTone, string> = {
  neutral: 'bg-[var(--aev-sunken)] text-[var(--aev-muted)] border-[var(--aev-line)]',
  accent: 'bg-[var(--aev-accent-soft)] text-[var(--aev-accent)] border-transparent',
  success: 'bg-[var(--aev-success-soft)] text-[var(--aev-success)] border-transparent',
  warning: 'bg-[var(--aev-warning-soft)] text-[var(--aev-warning)] border-transparent',
  danger: 'bg-[var(--aev-danger-soft)] text-[var(--aev-danger)] border-transparent',
  info: 'bg-[var(--aev-info-soft)] text-[var(--aev-info)] border-transparent',
};

export function Badge({ tone = 'neutral', children, icon, className = '' }: BadgeProps) {
  return (
    <span
      className={`inline-flex shrink-0 items-center gap-1 rounded-full border px-2.5 py-0.5 text-[11px] leading-4 font-semibold ${TONE_CLASSES[tone]} ${className}`}
    >
      {icon}
      {children}
    </span>
  );
}
