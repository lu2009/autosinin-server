import type { ButtonHTMLAttributes, ReactNode } from 'react';
import { Loader2 } from 'lucide-react';

export type ButtonVariant = 'primary' | 'secondary' | 'ghost' | 'danger';
export type ButtonSize = 'sm' | 'md' | 'icon';

interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  loading?: boolean;
  icon?: ReactNode;
}

const VARIANT_CLASSES: Record<ButtonVariant, string> = {
  primary:
    'bg-[var(--tint-blue)] text-[var(--on-tint)] hover:bg-[var(--tint-blue-hover)] border border-transparent shadow-xs',
  secondary:
    'bg-[var(--bg-surface)] text-[var(--label-primary)] border border-[var(--line-subtle)] hover:bg-[var(--bg-hover)] hover:border-[var(--line-strong)]',
  ghost:
    'bg-transparent text-[var(--label-secondary)] border border-transparent hover:text-[var(--label-primary)] hover:bg-[var(--bg-hover)]',
  danger:
    'bg-[var(--tint-red-soft)] text-[var(--tint-red-text)] border border-transparent hover:opacity-85',
};

const SIZE_CLASSES: Record<ButtonSize, string> = {
  sm: 'h-[32px] px-3 text-[12px] gap-1.5 rounded-[9px]',
  md: 'h-[36px] px-4 text-[13px] gap-1.5 rounded-[10px]',
  icon: 'h-[34px] w-[34px] p-0 rounded-[9px]',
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
      className={`inline-flex shrink-0 items-center justify-center font-medium transition-all active:scale-[0.98] disabled:cursor-not-allowed disabled:opacity-45 ${VARIANT_CLASSES[variant]} ${SIZE_CLASSES[size]} ${className}`}
      {...rest}
    >
      {loading ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : icon}
      {children}
    </button>
  );
}
