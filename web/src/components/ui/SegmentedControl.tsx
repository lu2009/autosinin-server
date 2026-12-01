export interface SegmentOption<T extends string> {
  value: T;
  label: string;
  badge?: string | number;
  disabled?: boolean;
}

interface SegmentedControlProps<T extends string> {
  value: T;
  options: readonly SegmentOption<T>[];
  onChange: (value: T) => void;
  className?: string;
}

export function SegmentedControl<T extends string>({
  value,
  options,
  onChange,
  className = '',
}: SegmentedControlProps<T>) {
  return (
    <div className={`aev-seg ${className}`} role="tablist">
      {options.map((opt) => {
        const active = opt.value === value;
        return (
          <button
            key={opt.value}
            type="button"
            role="tab"
            aria-selected={active}
            data-active={active ? 'true' : 'false'}
            disabled={opt.disabled}
            onClick={() => onChange(opt.value)}
            className="inline-flex items-center justify-center gap-1.5 whitespace-nowrap"
          >
            <span>{opt.label}</span>
            {opt.badge !== undefined && opt.badge !== '' && (
              <span
                className="tabular-nums rounded-full px-1.5 py-0.2 text-[10px] font-semibold"
                style={{
                  backgroundColor: active ? 'var(--aev-accent-soft)' : 'var(--aev-line)',
                  color: active ? 'var(--aev-accent)' : 'var(--aev-muted)',
                }}
              >
                {opt.badge}
              </span>
            )}
          </button>
        );
      })}
    </div>
  );
}
