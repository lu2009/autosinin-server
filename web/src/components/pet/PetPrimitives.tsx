import { useEffect, useState } from 'react';
import { X } from 'lucide-react';
import { PetDayReportDto, PetTimelineEventDto } from '../../api';
import { C, Mood, clock, durationMinutes, durationSeconds, kindIcon, kindLabel, kindTint } from './petUtils';

export function PetSheet({
  title,
  subtitle,
  variant = 'drawer',
  zIndexClass = 'z-50',
  onClose,
  headerActions,
  children,
}: {
  title: string;
  subtitle?: string;
  variant?: 'drawer' | 'modal';
  zIndexClass?: string;
  onClose: () => void;
  headerActions?: React.ReactNode;
  children: React.ReactNode;
}) {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);

  if (variant === 'modal') {
    return (
      <div
        className={`fixed inset-0 ${zIndexClass} flex items-center justify-center bg-black/45 p-4 backdrop-blur-[2px]`}
        onClick={onClose}
        role="dialog"
        aria-modal="true"
      >
        <div
          className="aev-sheet flex max-h-[88vh] w-full max-w-[440px] flex-col overflow-hidden rounded-[26px] border"
          style={{
            background: 'var(--aev-raised)',
            borderColor: C.line,
            boxShadow: 'var(--aev-shadow-lg)',
          }}
          onClick={(e) => e.stopPropagation()}
        >
          <div className="flex items-center justify-between border-b px-5 py-4" style={{ borderColor: C.line }}>
            <div className="min-w-0">
              <div className="truncate text-[17px] font-bold" style={{ color: C.ink }}>
                {title}
              </div>
              {subtitle && (
                <div className="mt-0.5 truncate text-[12px]" style={{ color: C.muted }}>
                  {subtitle}
                </div>
              )}
            </div>
            <div className="flex shrink-0 items-center gap-2">
              {headerActions}
              <button
                type="button"
                onClick={onClose}
                className="grid h-9 w-9 cursor-pointer place-items-center rounded-full transition-colors hover:opacity-80"
                style={{ background: C.sunken, color: C.muted }}
                aria-label="关闭"
              >
                <X className="h-4 w-4" />
              </button>
            </div>
          </div>
          {children}
        </div>
      </div>
    );
  }

  return (
    <div
      className={`fixed inset-0 ${zIndexClass} flex justify-end bg-black/45 backdrop-blur-[2px]`}
      onClick={onClose}
      role="dialog"
      aria-modal="true"
    >
      <div
        className="aev-sheet flex h-full w-full max-w-[460px] flex-col"
        style={{
          background: 'var(--aev-raised)',
          borderRadius: '28px 0 0 28px',
          boxShadow: 'var(--aev-shadow-lg)',
        }}
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between border-b px-5 py-4" style={{ borderColor: C.line }}>
          <div className="min-w-0">
            <div className="truncate text-[20px] font-bold leading-7" style={{ color: C.ink }}>
              {title}
            </div>
            {subtitle && (
              <div className="mt-0.5 truncate text-[12px]" style={{ color: C.muted }}>
                {subtitle}
              </div>
            )}
          </div>
          <div className="flex shrink-0 items-center gap-2">
            {headerActions}
            <button
              type="button"
              onClick={onClose}
              className="grid h-9 w-9 cursor-pointer place-items-center rounded-full transition-colors hover:opacity-80"
              style={{ background: C.sunken, color: C.muted }}
              aria-label="关闭"
            >
              <X className="h-4 w-4" />
            </button>
          </div>
        </div>
        {children}
      </div>
    </div>
  );
}

export function PetGlyph({ mood, tint, size = 132 }: { mood: Mood; tint: string; size?: number }) {
  const face = '#1C1B22';
  return (
    <svg viewBox="0 0 132 132" className="relative" style={{ width: size, height: size }} aria-hidden>
      <g className="aev-pet-breath">
        <ellipse cx="66" cy="112" rx="38" ry="5" fill="#000" opacity="0.08" />
        <path
          d="M66 24 C94 24 112 44 112 72 C112 98 94 112 66 112 C38 112 20 98 20 72 C20 44 38 24 66 24 Z"
          fill="var(--aev-pet-body)"
        />
        <path d="M66 26 L66 12" stroke={tint} strokeWidth="3.5" strokeLinecap="round" />
        <path d="M66 14 C58 4 44 4 42 10 C46 18 58 20 66 14 Z" fill={tint} />
        <path d="M66 12 C72 2 86 1 90 7 C86 15 74 18 66 12 Z" fill={tint} />
        {mood === 'SLEEP' ? (
          <g stroke={face} strokeWidth="3" strokeLinecap="round" fill="none">
            <path d="M46 68 q6 6 12 0" />
            <path d="M74 68 q6 6 12 0" />
          </g>
        ) : (
          <g className="aev-pet-blink">
            <ellipse cx={mood === 'BUSY' ? 54 : 52} cy={mood === 'BUSY' ? 66 : 68} rx="4" ry="5" fill={face} />
            <ellipse cx={mood === 'BUSY' ? 82 : 80} cy={mood === 'BUSY' ? 66 : 68} rx="4" ry="5" fill={face} />
          </g>
        )}
        {mood === 'WORRIED' && (
          <g stroke={face} strokeWidth="2.5" strokeLinecap="round">
            <path d="M45 62 L59 57" />
            <path d="M87 62 L73 57" />
          </g>
        )}
        {mood === 'SLEEP' ? (
          <text x="104" y="34" fill={C.faint} fontSize="13" fontWeight="600">
            z
          </text>
        ) : (
          <path
            d={mood === 'WORRIED' ? 'M60 86 q6 -4 12 0' : 'M60 84 q6 5 12 0'}
            stroke={face}
            strokeWidth="2.4"
            strokeLinecap="round"
            fill="none"
          />
        )}
        <ellipse cx="42" cy="82" rx="6" ry="3" fill="#FF8FA3" opacity="0.5" />
        <ellipse cx="90" cy="82" rx="6" ry="3" fill="#FF8FA3" opacity="0.5" />
      </g>
    </svg>
  );
}

export function Ring({ progress, tint }: { progress: number | null; tint: string }) {
  const r = 104;
  const c = 2 * Math.PI * r;
  return (
    <svg viewBox="0 0 220 220" className="absolute h-[220px] w-[220px] -rotate-90" aria-hidden>
      <circle cx="110" cy="110" r={r} fill="none" stroke={C.sunken} strokeWidth="12" opacity="0.9" />
      {progress != null && (
        <circle
          cx="110"
          cy="110"
          r={r}
          fill="none"
          stroke={tint}
          strokeWidth="12"
          strokeLinecap="round"
          strokeDasharray={c}
          strokeDashoffset={c * (1 - progress)}
          style={{ transition: 'stroke-dashoffset 1s linear, stroke 0.3s ease' }}
        />
      )}
    </svg>
  );
}

export function SectionLabel({ children, trailing }: { children: React.ReactNode; trailing?: React.ReactNode }) {
  return (
    <div className="flex items-end justify-between px-1 pb-2 pt-5">
      <span className="aev-section-label" style={{ padding: 0 }}>
        {children}
      </span>
      {trailing}
    </div>
  );
}

export function Segmented<T extends string>({
  options,
  value,
  onChange,
}: {
  options: { key: T; label: string; disabled?: boolean }[];
  value: T;
  onChange: (v: T) => void;
}) {
  return (
    <div className="aev-seg flex w-full">
      {options.map((o) => (
        <button key={o.key} type="button" data-active={o.key === value} disabled={o.disabled} onClick={() => onChange(o.key)}>
          {o.label}
        </button>
      ))}
    </div>
  );
}

export function AlertStrip({
  tint,
  title,
  body,
  actionLabel,
  onAction,
}: {
  tint: string;
  title: string;
  body: string;
  actionLabel?: string;
  onAction?: () => void;
}) {
  return (
    <div
      className="mt-4 flex items-start gap-3 rounded-[20px] px-4 py-3.5"
      style={{
        background: `color-mix(in srgb, ${tint} 10%, transparent)`,
        border: `1px solid color-mix(in srgb, ${tint} 25%, transparent)`,
      }}
    >
      <span
        className="mt-0.5 h-[22px] w-[22px] shrink-0 rounded-full"
        style={{ background: `color-mix(in srgb, ${tint} 18%, transparent)` }}
      >
        <span className="block h-full w-full rounded-full" style={{ boxShadow: `inset 0 0 0 2px ${tint}` }} />
      </span>
      <div className="min-w-0 flex-1">
        <div className="text-[14px] font-semibold" style={{ color: C.ink }}>
          {title}
        </div>
        <div className="mt-0.5 text-[12.5px]" style={{ color: C.muted }}>
          {body}
        </div>
        {actionLabel && onAction && (
          <button type="button" onClick={onAction} className="mt-1 cursor-pointer text-[12.5px] font-semibold" style={{ color: tint }}>
            {actionLabel} ›
          </button>
        )}
      </div>
    </div>
  );
}

export function SwitchRow({
  label,
  hint,
  checked,
  onChange,
}: {
  label: string;
  hint?: string;
  checked: boolean;
  onChange: (v: boolean) => void;
}) {
  return (
    <label className="flex min-h-[54px] cursor-pointer items-center justify-between gap-3 border-b py-3 last:border-b-0" style={{ borderColor: C.line }}>
      <span className="min-w-0">
        <span className="block text-[14.5px]" style={{ color: C.ink }}>
          {label}
        </span>
        {hint && (
          <span className="mt-0.5 block text-[12px]" style={{ color: C.muted }}>
            {hint}
          </span>
        )}
      </span>
      <span
        className="relative h-7 w-12 shrink-0 rounded-full transition-colors"
        style={{ background: checked ? C.accent : 'var(--aev-line-strong)' }}
      >
        <span
          className="absolute top-1 h-5 w-5 rounded-full transition-all"
          style={{ left: checked ? 26 : 4, background: checked ? 'var(--aev-on-accent)' : '#fff' }}
        />
        <input
          type="checkbox"
          checked={checked}
          onChange={(e) => onChange(e.target.checked)}
          className="absolute inset-0 h-full w-full cursor-pointer opacity-0"
        />
      </span>
    </label>
  );
}

export function NumberRow({
  label,
  hint,
  value,
  min,
  max,
  onChange,
}: {
  label: string;
  hint?: string;
  value: number;
  min: number;
  max: number;
  onChange: (v: number) => void;
}) {
  const [text, setText] = useState(String(value ?? min));
  const [editing, setEditing] = useState(false);
  useEffect(() => {
    if (!editing) setText(String(value ?? min));
  }, [value, editing, min]);
  const commit = () => {
    const n = Number(text);
    const clamped = Number.isFinite(n) ? Math.max(min, Math.min(max, n)) : min;
    setText(String(clamped));
    setEditing(false);
    if (clamped !== value) onChange(clamped);
  };
  return (
    <label className="flex min-h-[54px] items-center justify-between gap-3 border-b py-3 last:border-b-0" style={{ borderColor: C.line }}>
      <span className="min-w-0">
        <span className="block text-[14.5px]" style={{ color: C.ink }}>
          {label}
        </span>
        {hint && (
          <span className="mt-0.5 block text-[12px]" style={{ color: C.muted }}>
            {hint}
          </span>
        )}
      </span>
      <input
        type="number"
        className="aev-input aev-tnum !w-[104px] text-right"
        value={text}
        min={min}
        max={max}
        onFocus={() => setEditing(true)}
        onChange={(e) => {
          const raw = e.target.value;
          setText(raw);
          setEditing(true);
          const n = Number(raw);
          if (raw.trim() !== '' && Number.isFinite(n) && n >= min && n <= max) onChange(n);
        }}
        onBlur={commit}
        onKeyDown={(e) => {
          if (e.key === 'Enter') (e.target as HTMLInputElement).blur();
        }}
      />
    </label>
  );
}

export function Group({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <section className="pt-5">
      <div className="aev-section-label px-1 pb-2">{title}</div>
      <div className="rounded-[20px] px-4" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
        {children}
      </div>
    </section>
  );
}

export function TimelineRow({ event, live, last }: { event: PetTimelineEventDto; live: boolean; last: boolean }) {
  const tint = kindTint(event.kind);
  const Icon = kindIcon(event.kind);
  return (
    <div className="flex gap-3 px-4 py-3">
      <div className="flex w-5 flex-col items-center">
        <span
          className="mt-0.5 grid h-5 w-5 shrink-0 place-items-center rounded-full"
          style={{
            background: `color-mix(in srgb, ${tint} 15%, transparent)`,
            color: tint,
            boxShadow: live ? `0 0 0 3px color-mix(in srgb, ${tint} 20%, transparent)` : undefined,
          }}
        >
          <Icon className="h-3 w-3" />
        </span>
        {!last && <span className="mt-1.5 w-[2px] flex-1" style={{ background: C.line }} />}
      </div>
      <div className="min-w-0 flex-1 pb-0.5">
        <div className="flex items-baseline justify-between gap-2">
          <span className="truncate text-[14px] font-semibold" style={{ color: C.ink }}>
            {event.name || kindLabel(event.kind)}
          </span>
          <span className="aev-tnum shrink-0 text-[12px]" style={{ color: C.muted }}>
            {clock(event.atMs)}
          </span>
        </div>
        {(event.note || event.seconds > 0) && (
          <div className="mt-0.5 flex items-center gap-2 text-[12px]" style={{ color: C.muted }}>
            {event.note && <span className="truncate">{event.note}</span>}
            {event.seconds > 0 && <span className="aev-tnum shrink-0">{durationSeconds(event.seconds)}</span>}
          </div>
        )}
      </div>
    </div>
  );
}

export function ReportCard({ title, report }: { title: string; report: PetDayReportDto }) {
  const rows: { k: string; v: string; tint?: string }[] = [];
  if (report.goldDelta !== 0) rows.push({ k: '金币', v: `${report.goldDelta > 0 ? '+' : ''}${report.goldDelta}`, tint: C.work });
  if (report.studyMinutes > 0) rows.push({ k: '学习', v: durationMinutes(report.studyMinutes), tint: C.study });
  if (report.workMinutes > 0) rows.push({ k: '打工', v: durationMinutes(report.workMinutes), tint: C.work });
  if (report.adventure > 0) rows.push({ k: '冒险', v: `${report.adventure} 次`, tint: C.adventure });
  if (report.pk > 0) rows.push({ k: 'PK', v: `${report.pk} 场` });
  if (report.friendCare > 0) rows.push({ k: '互助', v: `${report.friendCare} 次`, tint: C.care });
  return (
    <div className="aev-card flex-1 p-4">
      <div className="text-[11px] font-semibold tracking-wider uppercase" style={{ color: C.muted }}>
        {title}
      </div>
      <div className="mt-2.5 flex flex-col gap-1.5">
        {rows.length === 0 ? (
          <span className="text-[12.5px]" style={{ color: C.faint }}>
            还没开始呢
          </span>
        ) : (
          rows.map((r) => (
            <div key={r.k} className="flex items-baseline justify-between text-[13px]">
              <span style={{ color: C.muted }}>{r.k}</span>
              <span className="aev-tnum font-semibold" style={{ color: r.tint ?? C.ink }}>
                {r.v}
              </span>
            </div>
          ))
        )}
      </div>
    </div>
  );
}
