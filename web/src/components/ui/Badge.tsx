import type { ReactNode } from 'react';

export type BadgeTone = 'neutral' | 'accent' | 'success' | 'warning' | 'danger';

interface BadgeProps {
  tone?: BadgeTone;
  dot?: boolean;
  children: ReactNode;
  icon?: ReactNode;
  className?: string;
}

const TONE_CLASSES: Record<BadgeTone, string> = {
  neutral: 'bg-[var(--bg-sunken)] text-[var(--label-secondary)]',
  accent: 'bg-[var(--tint-blue-soft)] text-[var(--tint-blue)]',
  success: 'bg-[var(--tint-green-soft)] text-[var(--tint-green-text)]',
  warning: 'bg-[var(--tint-orange-soft)] text-[var(--tint-orange-text)]',
  danger: 'bg-[var(--tint-red-soft)] text-[var(--tint-red-text)]',
};

const DOT_COLORS: Record<BadgeTone, string> = {
  neutral: 'var(--label-tertiary)',
  accent: 'var(--tint-blue)',
  success: 'var(--tint-green)',
  warning: 'var(--tint-orange)',
  danger: 'var(--tint-red)',
};

export function Badge({ tone = 'neutral', dot = false, children, icon, className = '' }: BadgeProps) {
  return (
    <span
      className={`inline-flex shrink-0 items-center gap-1.5 rounded-full px-2.5 py-0.5 text-[12px] leading-5 font-medium whitespace-nowrap ${TONE_CLASSES[tone]} ${className}`}
    >
      {dot && (
        <span
          className="h-1.5 w-1.5 rounded-full"
          style={{ backgroundColor: DOT_COLORS[tone] }}
        />
      )}
      {icon}
      {children}
    </span>
  );
}
