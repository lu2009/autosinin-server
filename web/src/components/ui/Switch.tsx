import { hapticImpact } from '../../lib/nativeBridge';

interface SwitchProps {
  checked: boolean;
  onChange: (checked: boolean) => void;
  label?: string;
  ariaLabel?: string;
  title?: string;
  disabled?: boolean;
}

export function Switch({ checked, onChange, label, ariaLabel, title, disabled = false }: SwitchProps) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={ariaLabel ?? label}
      disabled={disabled}
      title={title}
      onClick={() => {
        hapticImpact('LIGHT');
        onChange(!checked);
      }}
      className="inline-flex shrink-0 items-center gap-2 text-[12px] font-medium text-[var(--label-secondary)] transition-opacity disabled:cursor-not-allowed disabled:opacity-45"
    >
      <span
        className="relative inline-flex h-[22px] w-[38px] rounded-full transition-colors duration-200"
        style={{
          backgroundColor: checked ? 'var(--tint-green)' : 'var(--line-strong)',
        }}
      >
        <span
          className="absolute top-[2px] h-[18px] w-[18px] rounded-full bg-white shadow-xs transition-transform duration-200"
          style={{
            transform: checked ? 'translateX(18px)' : 'translateX(2px)',
          }}
        />
      </span>
      {label ? <span className={checked ? 'text-[var(--label-primary)]' : ''}>{label}</span> : null}
    </button>
  );
}
