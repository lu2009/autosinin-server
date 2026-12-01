interface SwitchProps {
  checked: boolean;
  onChange: (checked: boolean) => void;
  label?: string;
  title?: string;
  disabled?: boolean;
}

export function Switch({ checked, onChange, label, title, disabled = false }: SwitchProps) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      disabled={disabled}
      title={title}
      onClick={() => onChange(!checked)}
      className="inline-flex shrink-0 cursor-pointer items-center gap-2 text-[12px] font-medium transition-opacity disabled:cursor-not-allowed disabled:opacity-50"
      style={{ color: checked ? 'var(--aev-accent)' : 'var(--aev-muted)' }}
    >
      <span
        className="relative inline-flex h-[18px] w-[32px] rounded-full transition-colors"
        style={{
          backgroundColor: checked ? 'var(--aev-accent)' : 'var(--aev-line-strong)',
        }}
      >
        <span
          className="absolute top-[2px] h-[14px] w-[14px] rounded-full bg-white shadow-xs transition-all"
          style={{ left: checked ? '16px' : '2px' }}
        />
      </span>
      {label ? <span>{label}</span> : null}
    </button>
  );
}
