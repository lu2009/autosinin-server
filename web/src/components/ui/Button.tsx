import type { ButtonHTMLAttributes, ReactNode } from 'react';
import { Loader2 } from 'lucide-react';

export type ButtonVariant = 'primary' | 'secondary' | 'ghost' | 'danger';
export type ButtonSize = 'sm' | 'md';

interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  loading?: boolean;
  icon?: ReactNode;
}

const VARIANT_CLASSES: Record<ButtonVariant, string> = {
  primary:
    'bg-[var(--aev-accent)] text-[var(--aev-on-accent)] hover:bg-[var(--aev-accent-hover)] border border-transparent',
  secondary:
    'bg-[var(--aev-surface)] text-[var(--aev-ink)] border border-[var(--aev-line)] hover:border-[var(--aev-line-strong)] hover:bg-[var(--aev-sunken)]',
  ghost:
    'bg-transparent text-[var(--aev-muted)] border border-transparent hover:text-[var(--aev-ink)] hover:bg-[var(--aev-sunken)]',
  danger:
    'bg-[var(--aev-danger-soft)] text-[var(--aev-danger)] border border-transparent hover:opacity-85',
};

const SIZE_CLASSES: Record<ButtonSize, string> = {
  sm: 'min-h-[30px] px-3 py-1 text-[12px] gap-1.5',
  md: 'min-h-[36px] px-4 py-1.5 text-[13px] gap-1.5',
};

export function Button({
  variant = 'secondary',
  size = 'md',
  loading = false,
  icon,
  children,
  disabled,
  className = '',
  type = 'button',
  ...rest
}: ButtonProps) {
  return (
    <button
      type={type}
      disabled={disabled || loading}
      className={`inline-flex shrink-0 cursor-pointer items-center justify-center rounded-full font-semibold transition-all active:scale-[0.985] disabled:cursor-not-allowed disabled:opacity-45 ${VARIANT_CLASSES[variant]} ${SIZE_CLASSES[size]} ${className}`}
      {...rest}
    >
      {loading ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : icon}
      {children}
    </button>
  );
}
