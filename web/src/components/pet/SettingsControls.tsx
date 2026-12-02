import { useEffect, useState } from 'react';
import { ChevronRight } from 'lucide-react';
import { Switch } from '../ui/Switch';

export interface ChoiceOption {
  value: string;
  label: string;
  detail?: string;
}

export function SettingSwitchRow({
  label,
  onHint,
  offHint,
  checked,
  onChange,
}: {
  label: string;
  onHint: string;
  offHint?: string;
  checked: boolean;
  onChange: (v: boolean) => void;
}) {
  const hint = checked ? onHint : (offHint ?? onHint);
  return (
    <div className="flex items-center justify-between gap-3 px-4 py-3">
      <div className="min-w-0 flex-1">
        <div className="text-[14px] font-medium text-[var(--label-primary)]">{label}</div>
        <div className="mt-0.5 text-[12px] leading-snug text-[var(--label-secondary)]">{hint}</div>
      </div>
      <Switch checked={checked} onChange={onChange} ariaLabel={label} />
    </div>
  );
}

export function SettingChoiceRow({
  label,
  value,
  options,
  onChange,
}: {
  label: string;
  value: string;
  options: ChoiceOption[];
  onChange: (v: string) => void;
}) {
  const current = options.find((o) => o.value === value) ?? options[0];
  return (
    <div className="space-y-2 px-4 py-3">
      <div className="flex items-center justify-between gap-3">
        <div className="min-w-0 flex-1">
          <div className="text-[14px] font-medium text-[var(--label-primary)]">{label}</div>
          {current?.detail && (
            <div className="mt-0.5 text-[12px] leading-snug text-[var(--label-secondary)]">
              {current.detail}
            </div>
          )}
        </div>
        {options.length > 3 && (
          <select
            aria-label={label}
            className="aev-input !w-[152px] shrink-0"
            value={value}
            onChange={(e) => onChange(e.target.value)}
          >
            {options.map((o) => (
              <option key={o.value} value={o.value}>
                {o.label}
              </option>
            ))}
          </select>
        )}
      </div>
      {options.length <= 3 && (
        <div className="flex flex-wrap gap-1.5">
          {options.map((o) => {
            const active = o.value === value;
            return (
              <button
                key={o.value}
                type="button"
                onClick={() => {
                  if (!active) onChange(o.value);
                }}
                className={`rounded-full px-3 py-1 text-[13px] font-medium transition-colors ${
                  active
                    ? 'bg-[var(--tint-blue)] text-white'
                    : 'bg-[var(--bg-sunken)] text-[var(--label-secondary)] hover:text-[var(--label-primary)]'
                }`}
              >
                {o.label}
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
}

export function SettingNumberRow({
  label,
  hint,
  value,
  min = 0,
  max = 999999,
  step = 1,
  unit = '',
  presets,
  unlimitedValue,
  onChange,
}: {
  label: string;
  hint?: string;
  value: number;
  min?: number;
  max?: number;
  step?: number;
  unit?: string;
  presets?: number[];
  unlimitedValue?: number;
  onChange: (v: number) => void;
}) {
  const [text, setText] = useState(String(value));
  useEffect(() => {
    setText(String(value));
  }, [value]);

  const commitText = () => {
    const parsed = Number(text);
    if (!Number.isFinite(parsed)) {
      setText(String(value));
      return;
    }
    const clamped = Math.max(min, Math.min(max, step < 1 ? parsed : Math.round(parsed)));
    setText(String(clamped));
    if (clamped !== value) onChange(clamped);
  };

  return (
    <div className="space-y-2 px-4 py-3">
      <div className="flex items-center justify-between gap-3">
        <div className="min-w-0 flex-1">
          <div className="text-[14px] font-medium text-[var(--label-primary)]">{label}</div>
          {hint && (
            <div className="mt-0.5 text-[12px] leading-snug text-[var(--label-secondary)]">
              {hint}
            </div>
          )}
        </div>
        <div className="flex shrink-0 items-center gap-1.5">
          <input
            type="number"
            min={min}
            max={max}
            step={step}
            value={text}
            onChange={(e) => setText(e.target.value)}
            onBlur={commitText}
            onKeyDown={(e) => {
              if (e.key === 'Enter') {
                commitText();
                (e.target as HTMLInputElement).blur();
              }
            }}
            className="aev-input tabular-nums !w-[92px] text-right"
          />
          {unit && <span className="text-[12px] text-[var(--label-secondary)]">{unit}</span>}
        </div>
      </div>

      {(presets?.length || unlimitedValue !== undefined) && (
        <div className="flex flex-wrap gap-1.5">
          {unlimitedValue !== undefined && (
            <button
              type="button"
              onClick={() => onChange(unlimitedValue)}
              className={`rounded-full px-2.5 py-0.5 text-[12px] font-medium transition-colors ${
                value === unlimitedValue
                  ? 'bg-[var(--tint-blue)] text-white'
                  : 'bg-[var(--bg-sunken)] text-[var(--label-secondary)] hover:text-[var(--label-primary)]'
              }`}
            >
              不限
            </button>
          )}
          {(presets ?? []).map((p) => (
            <button
              key={p}
              type="button"
              onClick={() => onChange(p)}
              className={`tabular-nums rounded-full px-2.5 py-0.5 text-[12px] font-medium transition-colors ${
                value === p
                  ? 'bg-[var(--tint-blue)] text-white'
                  : 'bg-[var(--bg-sunken)] text-[var(--label-secondary)] hover:text-[var(--label-primary)]'
              }`}
            >
              {p}
              {unit}
            </button>
          ))}
        </div>
      )}
    </div>
  );
}

export function SettingTimeRow({
  label,
  hint,
  minutes,
  onChange,
}: {
  label: string;
  hint?: string;
  minutes: number;
  onChange: (min: number) => void;
}) {
  const safe = Number.isFinite(minutes) ? minutes : 0;
  const val = `${String(Math.floor(safe / 60) % 24).padStart(2, '0')}:${String(safe % 60).padStart(2, '0')}`;
  return (
    <div className="flex items-center justify-between gap-3 px-4 py-3">
      <div className="min-w-0 flex-1">
        <div className="text-[14px] font-medium text-[var(--label-primary)]">{label}</div>
        {hint && <div className="mt-0.5 text-[12px] text-[var(--label-secondary)]">{hint}</div>}
      </div>
      <input
        type="time"
        value={val}
        onChange={(e) => {
          const [h, m] = e.target.value.split(':').map(Number);
          if (Number.isFinite(h) && Number.isFinite(m)) onChange(h * 60 + m);
        }}
        className="aev-input tabular-nums !w-[112px] shrink-0"
      />
    </div>
  );
}

export function SettingTextRow({
  label,
  hint,
  value,
  placeholder,
  onChange,
}: {
  label: string;
  hint?: string;
  value: string;
  placeholder?: string;
  onChange: (v: string) => void;
}) {
  const [text, setText] = useState(value);
  useEffect(() => {
    setText(value);
  }, [value]);

  const commit = () => {
    const trimmed = text.trim();
    if (trimmed !== value) onChange(trimmed);
  };

  return (
    <div className="space-y-1.5 px-4 py-3">
      <div className="text-[14px] font-medium text-[var(--label-primary)]">{label}</div>
      {hint && <div className="text-[12px] text-[var(--label-secondary)]">{hint}</div>}
      <input
        type="text"
        value={text}
        placeholder={placeholder}
        onChange={(e) => setText(e.target.value)}
        onBlur={commit}
        onKeyDown={(e) => {
          if (e.key === 'Enter') {
            commit();
            (e.target as HTMLInputElement).blur();
          }
        }}
        className="aev-input"
      />
    </div>
  );
}

export function SettingNavRow({
  label,
  summary,
  onClick,
}: {
  label: string;
  summary: string;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className="flex w-full items-center justify-between gap-3 px-4 py-3 text-left transition-colors hover:bg-[var(--bg-sunken)]"
    >
      <div className="min-w-0 flex-1">
        <div className="text-[14px] font-medium text-[var(--label-primary)]">{label}</div>
        <div className="mt-0.5 text-[12px] leading-snug text-[var(--label-secondary)]">
          {summary}
        </div>
      </div>
      <ChevronRight className="h-4 w-4 shrink-0 text-[var(--label-tertiary)]" />
    </button>
  );
}
