import { useEffect, useMemo, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowDown,
  ArrowUp,
  BookOpen,
  Briefcase,
  CalendarRange,
  Check,
  Coins,
  Compass,
  Copy,
  Droplets,
  GripVertical,
  Heart,
  Plus,
  Power,
  RefreshCw,
  Save,
  SlidersHorizontal,
  Smile,
  Sparkles,
  Trash2,
  X,
  Zap,
} from 'lucide-react';
import { api, PetCatalogSnapshotDto, PetConfigDto, PetDayReportDto, PetOverviewDto, PetScheduleDto, PetScheduleRuleDto, PetScheduleStepDto, PetTimelineEventDto } from '../api';

interface PetPanelProps {
  uin: string;
}

type Mood = 'AWAKE' | 'BUSY' | 'SLEEP' | 'WORRIED';

const C = {
  accent: 'var(--aev-accent)',
  ink: 'var(--aev-ink)',
  muted: 'var(--aev-muted)',
  faint: 'var(--aev-faint)',
  sunken: 'var(--aev-sunken)',
  surface: 'var(--aev-surface)',
  line: 'var(--aev-line)',
  study: 'var(--aev-study)',
  work: 'var(--aev-work)',
  adventure: 'var(--aev-adventure)',
  care: 'var(--aev-care)',
  rest: 'var(--aev-rest)',
  success: 'var(--aev-success)',
  warning: 'var(--aev-warning)',
  danger: 'var(--aev-danger)',
};

const pad = (n: number) => String(n).padStart(2, '0');

function clock(at: number): string {
  const d = new Date(at);
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function countdown(ms: number): string {
  const total = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  return h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${pad(m)}:${pad(s)}`;
}

function durationMinutes(min: number): string {
  if (min <= 0) return '0 分';
  if (min < 60) return `${min} 分`;
  return min % 60 === 0 ? `${min / 60} 小时` : `${Math.floor(min / 60)} 小时 ${min % 60} 分`;
}

function durationSeconds(sec: number): string {
  if (sec <= 0) return '0 分';
  if (sec < 60) return `${sec} 秒`;
  if (sec % 60 !== 0 && sec < 600) return `${Math.floor(sec / 60)} 分 ${sec % 60} 秒`;
  return durationMinutes(Math.round(sec / 60));
}

function greeting(): string {
  const h = new Date().getHours();
  if (h >= 5 && h <= 10) return '早上好';
  if (h >= 11 && h <= 13) return '中午好';
  if (h >= 14 && h <= 18) return '下午好';
  return '晚上好';
}

function kindLabel(kind: string): string {
  switch (kind) {
    case 'study':
      return '学习';
    case 'work':
      return '打工';
    case 'adventure':
      return '冒险';
    case 'pk':
      return 'PK';
    case 'care':
      return '照顾';
    default:
      return '出门';
  }
}

function kindDoing(kind: string): string {
  switch (kind) {
    case 'study':
      return '正在上课';
    case 'work':
      return '正在打工';
    case 'adventure':
      return '正在冒险';
    case 'pk':
      return '正在 PK';
    default:
      return '正在忙';
  }
}

function kindTint(kind: string): string {
  switch (kind) {
    case 'study':
      return C.study;
    case 'work':
      return C.work;
    case 'adventure':
      return C.adventure;
    case 'care':
      return C.care;
    default:
      return C.accent;
  }
}

function kindIcon(kind: string) {
  switch (kind) {
    case 'study':
      return BookOpen;
    case 'work':
      return Briefcase;
    case 'adventure':
      return Compass;
    case 'care':
      return Heart;
    default:
      return Sparkles;
  }
}

function metric(value: number): string {
  const rounded = Math.round(value);
  return String(rounded);
}

function friendlyError(error: string): string {
  if (!error) return '';
  if (error.includes('1000100')) return '账号可能还没开通 QQ 宠物（服务器返回 1000100）';
  return error;
}

// ─── 团子 ─────────────────────────────────────────

function PetGlyph({ mood, tint, size = 132 }: { mood: Mood; tint: string; size?: number }) {
  const face = '#1C1B22';
  return (
    <svg viewBox="0 0 132 132" className="relative" style={{ width: size, height: size }} aria-hidden>
      <g className="aev-pet-breath">
        <ellipse cx="66" cy="112" rx="38" ry="5" fill="#000" opacity="0.08" />
        <path d="M66 24 C94 24 112 44 112 72 C112 98 94 112 66 112 C38 112 20 98 20 72 C20 44 38 24 66 24 Z" fill="var(--aev-pet-body)" />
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

function Ring({ progress, tint }: { progress: number | null; tint: string }) {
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

// ─── 小控件 ───────────────────────────────────────

function SectionLabel({ children, trailing }: { children: React.ReactNode; trailing?: React.ReactNode }) {
  return (
    <div className="flex items-end justify-between px-1 pb-2 pt-5">
      <span className="aev-section-label" style={{ padding: 0 }}>
        {children}
      </span>
      {trailing}
    </div>
  );
}

function Segmented<T extends string>({
  options,
  value,
  onChange,
}: {
  options: { key: T; label: string; disabled?: boolean }[];
  value: T;
  onChange: (v: T) => void;
}) {
  return (
    <div className="aev-seg">
      {options.map((o) => (
        <button key={o.key} type="button" data-active={o.key === value} disabled={o.disabled} onClick={() => onChange(o.key)}>
          {o.label}
        </button>
      ))}
    </div>
  );
}

function AlertStrip({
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
      className="mt-4 flex items-start gap-3 rounded-[22px] px-4 py-4"
      style={{ background: `color-mix(in srgb, ${tint} 10%, transparent)`, border: `1px solid color-mix(in srgb, ${tint} 25%, transparent)` }}
    >
      <span className="mt-0.5 h-[22px] w-[22px] shrink-0 rounded-full" style={{ background: `color-mix(in srgb, ${tint} 18%, transparent)` }}>
        <span className="block h-full w-full rounded-full" style={{ boxShadow: `inset 0 0 0 2px ${tint}` }} />
      </span>
      <div className="min-w-0 flex-1">
        <div className="text-[15px] font-semibold" style={{ color: C.ink }}>
          {title}
        </div>
        <div className="mt-0.5 text-[13px]" style={{ color: C.muted }}>
          {body}
        </div>
        {actionLabel && onAction && (
          <button type="button" onClick={onAction} className="mt-1 text-[13px] font-semibold" style={{ color: tint }}>
            {actionLabel} ›
          </button>
        )}
      </div>
    </div>
  );
}

// ─── 设置面板 ─────────────────────────────────────

function SwitchRow({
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
    <label className="flex min-h-[56px] cursor-pointer items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
      <span className="min-w-0">
        <span className="block text-[15px]" style={{ color: C.ink }}>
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

function NumberRow({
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
    <label className="flex min-h-[56px] items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
      <span className="min-w-0">
        <span className="block text-[15px]" style={{ color: C.ink }}>{label}</span>
        {hint && <span className="mt-0.5 block text-[12px]" style={{ color: C.muted }}>{hint}</span>}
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

function Group({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <section className="pt-5">
      <div className="aev-section-label px-1 pb-2">{title}</div>
      <div className="rounded-[22px] px-4" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
        {children}
      </div>
    </section>
  );
}


// ─── 自定义排班编辑器 ───────────────────────────────

const SCHEDULE_TEMPLATES: { name: string; steps: PetScheduleStepDto[]; blurb: string }[] = [
  {
    name: '打工为主',
    blurb: '打工 6 次 → 学习 2 次',
    steps: [
      { id: 't1', kind: 'work', goal: 'count', n: 6, enabled: true, career: 0, attr: '', dur: 0, groupName: '', itemName: '' },
      { id: 't2', kind: 'study', goal: 'count', n: 2, enabled: true, career: 0, attr: '', dur: 0, groupName: '', itemName: '' },
    ],
  },
  {
    name: '学习为主',
    blurb: '学习 6 次 → 打工 2 次',
    steps: [
      { id: 't1', kind: 'study', goal: 'count', n: 6, enabled: true, career: 0, attr: '', dur: 0, groupName: '', itemName: '' },
      { id: 't2', kind: 'work', goal: 'count', n: 2, enabled: true, career: 0, attr: '', dur: 0, groupName: '', itemName: '' },
    ],
  },
  {
    name: '学工与冒险轮换',
    blurb: '学习 90 分 → 打工 60 分 → 冒险 5 次',
    steps: [
      { id: 't1', kind: 'study', goal: 'minutes', n: 90, enabled: true, career: 0, attr: '', dur: 0, groupName: '', itemName: '' },
      { id: 't2', kind: 'work', goal: 'minutes', n: 60, enabled: true, career: 0, attr: '', dur: 0, groupName: '', itemName: '' },
      { id: 't3', kind: 'adventure', goal: 'count', n: 5, enabled: true, career: 0, attr: '', dur: 0, groupName: '', itemName: '' },
    ],
  },
];

function ScheduleEditor({
  schedule,
  onChange,
  catalog,
  onRefreshCatalog,
}: {
  schedule: PetScheduleDto;
  onChange: (next: PetScheduleDto) => void;
  catalog?: PetCatalogSnapshotDto;
  onRefreshCatalog?: () => Promise<void>;
}) {
  const steps = schedule.steps ?? [];
  const rules = schedule.rules ?? [];
  const [notice, setNotice] = useState('');
  const [editStep, setEditStep] = useState<number | null>(null);
  const [editRule, setEditRule] = useState<number | null>(null);
  const [dragIndex, setDragIndex] = useState<number | null>(null);

  const clampInt = (v: number, min: number, max: number, fallback: number) => {
    const n = Number.isFinite(v) ? Math.round(v) : fallback;
    return Math.max(min, Math.min(max, n));
  };

  const normalizeSteps = (raw: PetScheduleStepDto[]) => {
    const seen = new Set<string>();
    let foreverDowngraded = false;
    const out = raw.map((s, i) => {
      let id = (s.id ?? '').trim() || `s${i}`;
      if (seen.has(id)) {
        let k = 2;
        while (seen.has(`${id}-${k}`)) k++;
        id = `${id}-${k}`;
      }
      seen.add(id);
      const kind = ['study', 'work', 'adventure'].includes(s.kind) ? s.kind : 'study';
      let goal = ['count', 'minutes', 'forever'].includes(s.goal) ? s.goal : 'count';
      if (goal === 'forever' && i !== raw.length - 1) {
        goal = 'count';
        foreverDowngraded = true;
      }
      const n = goal === 'forever'
        ? 0
        : goal === 'minutes'
          ? clampInt(s.n, 5, 720, 30)
          : clampInt(s.n, 1, 99, 1);
      const attr = ['', '力量', '智力', '魅力', '随机'].includes(s.attr ?? '') ? s.attr ?? '' : '';
      return {
        ...s,
        id,
        kind,
        sub: Math.max(0, Number(s.sub ?? 0)),
        goal,
        n,
        enabled: s.enabled !== false,
        career: Math.max(0, clampInt(s.career ?? 0, 0, 9999, 0)),
        attr,
        dur: clampInt(s.dur ?? 0, 0, 720, 0),
        groupName: (s.groupName ?? '').slice(0, 40),
        itemName: (s.itemName ?? '').slice(0, 40),
      };
    });
    if (foreverDowngraded) {
      setNotice('只有最后一步允许「无限 forever」，已自动把前面的步骤改为按次数。');
    }
    return out;
  };

  const normalizeRules = (raw: PetScheduleRuleDto[]) => {
    const conds = ['gold_below', 'stamina_below', 'clean_below', 'study_fee_unaffordable', 'step_unavailable', 'pay_tired'];
    const thens = ['pause', 'work', 'study', 'adventure', 'care', 'skip_step'];
    const seen = new Set<string>();
    return raw.slice(0, 20).map((r, i) => {
      let id = (r.id ?? '').trim() || `r${i}`;
      if (seen.has(id)) {
        let k = 2;
        while (seen.has(`${id}-${k}`)) k++;
        id = `${id}-${k}`;
      }
      seen.add(id);
      return {
        ...r,
        id,
        cond: conds.includes(r.cond) ? r.cond : 'step_unavailable',
        value: clampInt(r.value ?? 0, 0, 1_000_000, 0),
        then: thens.includes(r.then) ? r.then : 'skip_step',
      };
    });
  };

  const setSteps = (next: PetScheduleStepDto[]) => onChange({ ...schedule, steps: normalizeSteps(next) });
  const setRules = (next: PetScheduleRuleDto[]) => onChange({ ...schedule, rules: normalizeRules(next) });

  const updateStep = (idx: number, patch: Partial<PetScheduleStepDto>) => {
    const next = [...steps];
    next[idx] = { ...next[idx], ...patch };
    setSteps(next);
  };

  const moveStep = (idx: number, delta: -1 | 1) => {
    const target = idx + delta;
    if (target < 0 || target >= steps.length) return;
    const next = [...steps];
    const [item] = next.splice(idx, 1);
    next.splice(target, 0, item);
    setSteps(next);
  };

  const duplicateStep = (idx: number) => {
    const src = steps[idx];
    const copy: PetScheduleStepDto = { ...src, id: `s${Date.now().toString(36)}${steps.length}` };
    const next = [...steps];
    next.splice(idx + 1, 0, copy);
    setSteps(next);
  };

  const reorderStep = (from: number, to: number) => {
    if (from === to || from < 0 || to < 0 || from >= steps.length || to >= steps.length) return;
    const next = [...steps];
    const [moved] = next.splice(from, 1);
    next.splice(to, 0, moved);
    setSteps(next);
  };

  const addStep = () => {
    const id = `s${Date.now().toString(36)}${steps.length}`;
    setSteps([
      ...steps,
      {
        id,
        kind: 'work',
        sub: 0,
        goal: 'count',
        n: 1,
        enabled: true,
        career: 0,
        attr: '',
        dur: 0,
        groupName: '',
        itemName: '',
      },
    ]);
    setEditStep(steps.length);
  };

  const addRule = () => {
    if (rules.length >= 20) {
      setNotice('规则最多 20 条。');
      return;
    }
    setRules([
      ...rules,
      {
        id: `r${Date.now().toString(36)}${rules.length}`,
        cond: 'stamina_below',
        value: 30,
        then: 'care',
      },
    ]);
    setEditRule(rules.length);
  };

  const templates = SCHEDULE_TEMPLATES;

  return (
    <Group title="排班">
      <div className="flex flex-wrap items-center gap-2 border-b py-3" style={{ borderColor: C.line }}>
        <CalendarRange className="h-4 w-4" style={{ color: C.accent }} />
        <label className="flex items-center gap-2 text-[13px]">
          <input
            type="checkbox"
            checked={schedule.enabled}
            onChange={(e) => onChange({ ...schedule, enabled: e.target.checked })}
          />
          启用排班
        </label>
        <span className="text-[12px]" style={{ color: C.muted }}>
          启用且至少一步启用才接管主任务
        </span>
        <select
          className="aev-input ml-auto !w-[132px]"
          value={schedule.wrap}
          onChange={(e) => onChange({ ...schedule, wrap: e.target.value })}
        >
          <option value="loop">回到第一步继续</option>
          <option value="stop">停下来等明天</option>
        </select>
      </div>

      {notice && (
        <div className="py-2 text-[12px]" style={{ color: C.warning }}>
          {notice}
        </div>
      )}

      <div className="flex items-center justify-between py-2">
        <span className="text-[13px] font-medium">步骤</span>
        <button type="button" className="aev-btn aev-btn-secondary" onClick={addStep}>
          <Plus className="mr-1 h-3.5 w-3.5" /> 添加步骤
        </button>
      </div>

      {steps.length === 0 && (
        <div className="pb-3">
          <div className="text-[12px]" style={{ color: C.muted }}>
            还没有排班。可以从模板开始，或自己添加步骤。
          </div>
          <div className="mt-2 grid grid-cols-1 gap-2 sm:grid-cols-3">
            {templates.map((tpl) => (
              <button
                key={tpl.name}
                type="button"
                onClick={() => onChange({ ...schedule, enabled: true, steps: normalizeSteps(tpl.steps), rules })}
                className="rounded-[16px] px-3 py-2 text-left"
                style={{ background: C.sunken, border: `1px solid ${C.line}` }}
              >
                <span className="block text-[13px] font-medium">{tpl.name}</span>
                <span className="mt-0.5 block text-[11px]" style={{ color: C.muted }}>
                  {tpl.steps.map((s) => `${s.kind === 'study' ? '学习' : s.kind === 'work' ? '打工' : '冒险'}${s.goal === 'forever' ? '无限' : `${s.n}${s.goal === 'minutes' ? '分' : '次'}`}`).join(' → ')}
                </span>
              </button>
            ))}
          </div>
        </div>
      )}

      {steps.map((st, idx) => (
        <div
          key={st.id || idx}
          className="mt-2 rounded-[18px] px-3 py-3"
          style={{ background: C.surface, border: `1px solid ${C.line}`, opacity: dragIndex === idx ? 0.6 : 1 }}
          draggable
          onDragStart={() => setDragIndex(idx)}
          onDragOver={(e) => e.preventDefault()}
          onDrop={(e) => {
            e.preventDefault();
            if (dragIndex !== null) reorderStep(dragIndex, idx);
            setDragIndex(null);
          }}
          onDragEnd={() => setDragIndex(null)}
        >
          <div className="flex items-start gap-2">
            <span className="mt-0.5 cursor-grab" style={{ color: C.faint }} title="拖动排序">
              <GripVertical className="h-4 w-4" />
            </span>
            <button type="button" className="min-w-0 flex-1 text-left" onClick={() => setEditStep(idx)}>
              <div className="truncate text-[13px] font-medium">
                {idx + 1} {kindLabel(st.kind)} · {scheduleGroupText(st)}
              </div>
              <div className="mt-0.5 truncate text-[12px]" style={{ color: C.muted }}>
                {scheduleItemText(st)} · {scheduleGoalText(st)}
              </div>
            </button>
            <label className="flex shrink-0 items-center gap-1 text-[11px]" style={{ color: C.muted }}>
              <input
                type="checkbox"
                checked={st.enabled}
                onChange={(e) => updateStep(idx, { enabled: e.target.checked })}
              />
              启用
            </label>
          </div>
          <div className="mt-2 flex items-center gap-1 border-t pt-2 text-[11px]" style={{ borderColor: C.line, color: C.muted }}>
            <button type="button" className="rounded px-2 py-1" style={{ background: C.sunken }} onClick={() => moveStep(idx, -1)} disabled={idx === 0}>
              <ArrowUp className="mr-0.5 inline h-3 w-3" />上移
            </button>
            <button type="button" className="rounded px-2 py-1" style={{ background: C.sunken }} onClick={() => moveStep(idx, 1)} disabled={idx === steps.length - 1}>
              <ArrowDown className="mr-0.5 inline h-3 w-3" />下移
            </button>
            <button type="button" className="rounded px-2 py-1" style={{ background: C.sunken }} onClick={() => duplicateStep(idx)}>
              <Copy className="mr-0.5 inline h-3 w-3" />复制
            </button>
            <button
              type="button"
              className="ml-auto rounded px-2 py-1"
              style={{ background: `color-mix(in srgb, ${C.danger} 12%, transparent)`, color: C.danger }}
              onClick={() => {
                setSteps(steps.filter((_, i) => i !== idx));
                setEditStep(null);
              }}
            >
              <Trash2 className="mr-0.5 inline h-3 w-3" />删除
            </button>
          </div>
        </div>
      ))}

      <div className="mt-3 flex items-center justify-between border-t pt-3" style={{ borderColor: C.line }}>
        <div>
          <div className="text-[13px] font-medium">例外规则</div>
          <div className="text-[11px]" style={{ color: C.muted }}>
            规则从上往下匹配，第一条命中的生效。喂食洗澡永远优先，不用写进排班。
          </div>
        </div>
        <button type="button" className="aev-btn aev-btn-secondary" onClick={addRule} disabled={rules.length >= 20}>
          <Plus className="mr-1 h-3.5 w-3.5" /> 添加规则（{rules.length}/20）
        </button>
      </div>

      {rules.length === 0 && (
        <div className="py-3 text-[12px]" style={{ color: C.muted }}>
          未配置规则时，步骤做不了会默认跳过。
        </div>
      )}

      {rules.map((r, idx) => (
        <button
          key={r.id || idx}
          type="button"
          onClick={() => setEditRule(idx)}
          className="flex w-full items-center gap-2 border-b py-2.5 text-left text-[12px]"
          style={{ borderColor: C.line }}
        >
          <span className="min-w-0 flex-1">{ruleSentenceText(r)}</span>
          <span className="shrink-0" style={{ color: C.accent }}>编辑</span>
        </button>
      ))}

      {editStep !== null && steps[editStep] && (
        <StepEditModal
          step={steps[editStep]}
          catalog={catalog}
          onRefreshCatalog={onRefreshCatalog}
          index={editStep}
          isLast={editStep === steps.length - 1}
          onChange={(patch) => updateStep(editStep, patch)}
          onDelete={() => {
            setSteps(steps.filter((_, i) => i !== editStep));
            setEditStep(null);
          }}
          onClose={() => setEditStep(null)}
        />
      )}

      {editRule !== null && rules[editRule] && (
        <RuleEditModal
          rule={rules[editRule]}
          onChange={(patch) => {
            const next = [...rules];
            next[editRule] = { ...next[editRule], ...patch };
            setRules(next);
          }}
          onDelete={() => {
            setRules(rules.filter((_, i) => i !== editRule));
            setEditRule(null);
          }}
          onClose={() => setEditRule(null)}
        />
      )}
    </Group>
  );
}


function StepEditModal({
  step,
  catalog,
  onRefreshCatalog,
  index,
  isLast,
  onChange,
  onDelete,
  onClose,
}: {
  step: PetScheduleStepDto;
  catalog?: PetCatalogSnapshotDto;
  onRefreshCatalog?: () => Promise<void>;
  index: number;
  isLast: boolean;
  onChange: (patch: Partial<PetScheduleStepDto>) => void;
  onDelete: () => void;
  onClose: () => void;
}) {
  const catalogItems =
    step.kind === 'work'
      ? catalog?.jobs ?? []
      : step.kind === 'study'
        ? catalog?.courses ?? []
        : catalog?.adventures ?? [];
  const items = catalogItems.filter((it) => {
    if (!it.canDo) return false;
    if (step.kind === 'work' && step.career > 0 && it.career !== step.career) return false;
    if (step.kind === 'study' && step.attr && it.attr !== step.attr) return false;
    return true;
  });
  const [refreshing, setRefreshing] = useState(false);
  return (
    <div className="fixed inset-0 z-[60] flex items-center justify-center p-4" style={{ background: 'rgba(10,10,14,0.45)' }} onClick={onClose}>
      <div
        className="max-h-[86vh] w-full max-w-[420px] overflow-y-auto rounded-[24px] p-4"
        style={{ background: 'var(--aev-raised)', border: `1px solid ${C.line}` }}
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between">
          <div>
            <div className="text-[20px] font-semibold">第 {index + 1} 步</div>
            <div className="text-[12px]" style={{ color: C.muted }}>做什么，做到什么程度</div>
          </div>
          <button type="button" onClick={onClose} className="grid h-9 w-9 place-items-center rounded-full" style={{ background: C.sunken, color: C.muted }}>
            <X className="h-4 w-4" />
          </button>
        </div>

        <label className="mt-4 block text-[12px]" style={{ color: C.muted }}>
          做什么
          <select
            className="aev-input mt-1"
            value={step.kind}
            onChange={(e) => onChange({ kind: e.target.value, sub: 0, career: 0, attr: '', groupName: '', itemName: '' })}
          >
            <option value="work">打工</option>
            <option value="study">学习</option>
            <option value="adventure">冒险</option>
          </select>
        </label>

        {step.kind === 'work' && (
          <label className="mt-3 block text-[12px]" style={{ color: C.muted }}>
            去哪打工
            <input
              type="number"
              className="aev-input aev-tnum mt-1"
              min={0}
              value={step.career}
              onChange={(e) => onChange({ career: Number(e.target.value), groupName: '' })}
            />
            <span className="mt-1 block text-[11px]">0 = 任意职业</span>
          </label>
        )}

        {step.kind === 'study' && (
          <label className="mt-3 block text-[12px]" style={{ color: C.muted }}>
            加哪个属性
            <select className="aev-input mt-1" value={step.attr} onChange={(e) => onChange({ attr: e.target.value })}>
              <option value="">任意属性</option>
              <option value="力量">力量</option>
              <option value="智力">智力</option>
              <option value="魅力">魅力</option>
              <option value="随机">随机</option>
            </select>
          </label>
        )}

        <label className="mt-3 block text-[12px]" style={{ color: C.muted }}>
          做哪一条
          {items.length === 0 ? (
            <div className="mt-1 rounded-xl px-3 py-2 text-[12px]" style={{ background: C.sunken }}>
              目录还没读到，先按「自动选最划算的」执行。
              {onRefreshCatalog && (
                <button
                  type="button"
                  className="mt-2 block text-[12px] font-medium"
                  style={{ color: C.accent }}
                  disabled={refreshing}
                  onClick={async () => {
                    setRefreshing(true);
                    try { await onRefreshCatalog(); } finally { setRefreshing(false); }
                  }}
                >
                  {refreshing ? '正在刷新…' : '刷新目录'}
                </button>
              )}
            </div>
          ) : (
            <select
              className="aev-input mt-1"
              value={items.some((it) => it.name === step.itemName) ? step.itemName : ''}
              onChange={(e) => {
                const name = e.target.value;
                const item = items.find((it) => it.name === name);
                if (!item) {
                  onChange({ itemName: '', sub: 0, dur: 0 });
                  return;
                }
                onChange({
                  itemName: item.name,
                  sub: item.sub,
                  dur: item.durationMin,
                  ...(step.kind === 'work' ? { career: item.career } : {}),
                  ...(step.kind === 'study' ? { attr: item.attr } : {}),
                });
              }}
            >
              <option value="">自动选最划算的</option>
              {items.map((it) => (
                <option key={`${it.name}-${it.sub}`} value={it.name}>
                  {it.name} · {durationText(it.durationMin)}
                  {step.kind === 'study' && it.attr ? ` · +${it.attr}` : ''}
                  {step.kind === 'study' && it.fee > 0 ? ` · 学费 ${it.fee}` : ''}
                </option>
              ))}
            </select>
          )}
          {onRefreshCatalog && (
            <button
              type="button"
              className="mt-1 text-[11px]"
              style={{ color: C.accent }}
              disabled={refreshing}
              onClick={async () => {
                setRefreshing(true);
                try { await onRefreshCatalog(); } finally { setRefreshing(false); }
              }}
            >
              {refreshing ? '正在刷新…' : '刷新目录'}
            </button>
          )}
        </label>

        <label className="mt-3 block text-[12px]" style={{ color: C.muted }}>
          做到什么程度
          <select
            className="aev-input mt-1"
            value={step.goal}
            onChange={(e) => {
              const goal = e.target.value;
              onChange({ goal, n: goal === 'forever' ? 0 : goal === 'minutes' ? 30 : 1 });
            }}
          >
            <option value="count">做够次数</option>
            <option value="minutes">做够时长</option>
            {isLast && <option value="forever">一直循环</option>}
          </select>
        </label>

        {step.goal !== 'forever' && (
          <label className="mt-3 block text-[12px]" style={{ color: C.muted }}>
            {step.goal === 'minutes' ? '做多久（分钟）' : '做几次'}
            <input
              type="number"
              className="aev-input aev-tnum mt-1"
              min={step.goal === 'minutes' ? 5 : 1}
              max={step.goal === 'minutes' ? 720 : 99}
              value={step.n}
              onChange={(e) => onChange({ n: Number(e.target.value) })}
            />
          </label>
        )}

        <div className="mt-4 flex gap-2 border-t pt-3" style={{ borderColor: C.line }}>
          <button type="button" className="aev-btn aev-btn-secondary" onClick={onDelete} style={{ color: C.danger }}>
            删除这一步
          </button>
          <button type="button" className="aev-btn aev-btn-primary flex-1" onClick={onClose}>
            完成
          </button>
        </div>
      </div>
    </div>
  );
}

function RuleEditModal({
  rule,
  onChange,
  onDelete,
  onClose,
}: {
  rule: PetScheduleRuleDto;
  onChange: (patch: Partial<PetScheduleRuleDto>) => void;
  onDelete: () => void;
  onClose: () => void;
}) {
  const numeric = ['gold_below', 'stamina_below', 'clean_below'].includes(rule.cond);
  return (
    <div className="fixed inset-0 z-[60] flex items-center justify-center p-4" style={{ background: 'rgba(10,10,14,0.45)' }} onClick={onClose}>
      <div
        className="w-full max-w-[420px] rounded-[24px] p-4"
        style={{ background: 'var(--aev-raised)', border: `1px solid ${C.line}` }}
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between">
          <div>
            <div className="text-[20px] font-semibold">例外规则</div>
            <div className="text-[12px]" style={{ color: C.muted }}>什么时候，怎么办</div>
          </div>
          <button type="button" onClick={onClose} className="grid h-9 w-9 place-items-center rounded-full" style={{ background: C.sunken, color: C.muted }}>
            <X className="h-4 w-4" />
          </button>
        </div>

        <label className="mt-4 block text-[12px]" style={{ color: C.muted }}>
          什么时候
          <select
            className="aev-input mt-1"
            value={rule.cond}
            onChange={(e) => {
              const cond = e.target.value;
              onChange({ cond, value: cond === 'gold_below' ? 500 : ['stamina_below', 'clean_below'].includes(cond) ? 30 : 0 });
            }}
          >
            <option value="gold_below">金币低于</option>
            <option value="stamina_below">体力低于</option>
            <option value="clean_below">清洁低于</option>
            <option value="study_fee_unaffordable">学费不够</option>
            <option value="step_unavailable">这一步当前做不了</option>
            <option value="pay_tired">今日已判疲劳</option>
          </select>
        </label>

        {numeric && (
          <label className="mt-3 block text-[12px]" style={{ color: C.muted }}>
            低于多少
            <input
              type="number"
              className="aev-input aev-tnum mt-1"
              min={0}
              max={rule.cond === 'gold_below' ? 100000 : 100}
              value={rule.value}
              onChange={(e) => onChange({ value: Number(e.target.value) })}
            />
          </label>
        )}

        <label className="mt-3 block text-[12px]" style={{ color: C.muted }}>
          怎么办
          <select className="aev-input mt-1" value={rule.then} onChange={(e) => onChange({ then: e.target.value })}>
            <option value="skip_step">跳过这一步</option>
            <option value="pause">停下来</option>
            <option value="work">去打工</option>
            <option value="study">去学习</option>
            <option value="adventure">去冒险</option>
            <option value="care">先照顾</option>
          </select>
        </label>

        <div className="mt-4 flex gap-2 border-t pt-3" style={{ borderColor: C.line }}>
          <button type="button" className="aev-btn aev-btn-secondary" onClick={onDelete} style={{ color: C.danger }}>
            删除规则
          </button>
          <button type="button" className="aev-btn aev-btn-primary flex-1" onClick={onClose}>
            完成
          </button>
        </div>
      </div>
    </div>
  );
}

function SettingsSheet({
  pet,
  onClose,
  onSave,
  saving,
  onRun,
  running,
  saveError,
  onRefreshCatalog,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  onSave: (cfg: PetConfigDto) => void;
  saving: boolean;
  onRun: () => void;
  running: boolean;
  saveError?: string;
  onRefreshCatalog: () => Promise<void>;
}) {
  const [draft, setDraft] = useState<PetConfigDto>({ ...pet.config });
  const draftRef = useRef(draft);
  draftRef.current = draft;
  const dirty = JSON.stringify(draft) !== JSON.stringify(pet.config);
  const close = () => {
    if (dirty && !window.confirm('有未保存的策略修改，确定放弃并关闭？')) return;
    onClose();
  };
  const discard = () => {
    if (!dirty) return;
    if (!window.confirm('放弃所有未保存的修改？')) return;
    setDraft({ ...pet.config });
  };
  useEffect(() => {
    const w = window as unknown as { __petDirty?: boolean };
    w.__petDirty = dirty;
    return () => {
      w.__petDirty = false;
    };
  }, [dirty]);

  useEffect(() => {
    if (!dirty) return;
    const handler = (e: BeforeUnloadEvent) => {
      e.preventDefault();
      e.returnValue = '';
    };
    window.addEventListener('beforeunload', handler);
    return () => window.removeEventListener('beforeunload', handler);
  }, [dirty]);
  const set = <K extends keyof PetConfigDto>(key: K, value: PetConfigDto[K]) => setDraft((d) => ({ ...d, [key]: value }));
  const schedule = draft.schedule ?? { enabled: false, wrap: 'loop', steps: [], rules: [] };
  return (
    <div className="fixed inset-0 z-50 flex justify-end" style={{ background: 'rgba(10,10,14,0.45)' }} onClick={close}>
      <div
        className="aev-sheet flex h-full w-full max-w-[440px] flex-col"
        style={{ background: 'var(--aev-raised)', borderRadius: '32px 0 0 32px' }}
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between border-b px-5 py-4" style={{ borderColor: C.line }}>
          <div>
            <div className="text-[24px] font-bold leading-8">设置</div>
            <div className="text-[12px]" style={{ color: C.muted }}>所有改动保存后生效</div>
          </div>
          <button
            type="button"
            onClick={close}
            className="grid h-10 w-10 place-items-center rounded-full"
            style={{ background: C.sunken, color: C.muted }}
            aria-label="关闭设置"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="aev-tnum flex-1 overflow-y-auto px-5 pb-6">
          <Group title="托管">
            <SwitchRow label="宠物托管" hint="关掉后调度器不发任何宠物包" checked={draft.enabled} onChange={(v) => set('enabled', v)} />
            <SwitchRow label="允许付费动作" hint="服务端默认硬锁；保存后以服务端返回的最终配置为准" checked={draft.allowPaidActions} onChange={(v) => set('allowPaidActions', v)} />
          </Group>

          <Group title="后台运行">
            <SwitchRow label="夜间暂停" hint="在设定时段不发任何请求：不派新活、不照顾、不轮询，到期任务也先不结算" checked={draft.nightPauseEnabled} onChange={(v) => set('nightPauseEnabled', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">夜间暂停开始</span>
              <input
                type="time"
                className="aev-input aev-tnum !w-[104px]"
                value={`${String(Math.floor((draft.nightStartMin ?? 90) / 60)).padStart(2, '0')}:${String((draft.nightStartMin ?? 90) % 60).padStart(2, '0')}`}
                onChange={(e) => {
                  const [h, m] = e.target.value.split(':').map(Number);
                  if (Number.isFinite(h) && Number.isFinite(m)) set('nightStartMin', h * 60 + m);
                }}
              />
            </div>
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">夜间暂停结束</span>
              <input
                type="time"
                className="aev-input aev-tnum !w-[104px]"
                value={`${String(Math.floor((draft.nightEndMin ?? 390) / 60)).padStart(2, '0')}:${String((draft.nightEndMin ?? 390) % 60).padStart(2, '0')}`}
                onChange={(e) => {
                  const [h, m] = e.target.value.split(':').map(Number);
                  if (Number.isFinite(h) && Number.isFinite(m)) set('nightEndMin', h * 60 + m);
                }}
              />
            </div>
            <div className="py-2 text-[12px]" style={{ color: C.muted }}>
              开始晚于结束就是跨过零点，比如 23:00 到 02:00。
            </div>
            <NumberRow label="巡检周期" hint="秒；空闲时多久看一次" value={draft.idleRecheckSeconds} min={60} max={86400} onChange={(v) => set('idleRecheckSeconds', v)} />
            <NumberRow label="动作间隔最小" hint="毫秒" value={draft.minActionDelayMs} min={0} max={60000} onChange={(v) => set('minActionDelayMs', v)} />
            <NumberRow label="动作间隔最大" hint="毫秒" value={draft.maxActionDelayMs} min={0} max={60000} onChange={(v) => set('maxActionDelayMs', v)} />
          </Group>

          <Group title="干活">
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">干活方式</span>
              <select className="aev-input !w-[140px]" value={draft.advMode} onChange={(e) => setDraft((d) => ({
                ...d,
                advMode: e.target.value,
                workEnabled: ['auto', 'mix', 'custom'].includes(e.target.value),
                studyEnabled: ['auto', 'mix', 'custom'].includes(e.target.value),
                adventureEnabled: e.target.value !== 'custom',
              }))}>
                <option value="auto">最优调度</option>
                <option value="mix">学习优先</option>
                <option value="work">打工优先</option>
                <option value="only">只冒险</option>
                <option value="custom">排班</option>
              </select>
            </div>
            <SwitchRow label="最优调度" hint="按下面选的目标算出今天的最优安排，每做完一趟重新算" checked={draft.usePlanner} onChange={(v) => set('usePlanner', v)} />
            <SwitchRow label="打工" hint="按目标择优开岗" checked={draft.workEnabled} onChange={(v) => set('workEnabled', v)} />
            <SwitchRow label="学习" hint="按属性偏好选课" checked={draft.studyEnabled} onChange={(v) => set('studyEnabled', v)} />
            <SwitchRow label="冒险" hint="不占疲劳，按目录收益排序" checked={draft.adventureEnabled} onChange={(v) => set('adventureEnabled', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">优先什么</span>
              <select className="aev-input !w-[140px]" value={draft.goal} onChange={(e) => set('goal', e.target.value as PetConfigDto['goal'])}>
                <option value="GOLD">金币优先</option>
                <option value="POINTS">工分优先</option>
                <option value="ATTR">属性优先</option>
              </select>
            </div>
            <SwitchRow label="均衡学习" hint="力量/智力/魅力三属性轮转" checked={draft.balancedStudy} onChange={(v) => set('balancedStudy', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">练什么</span>
              <select className="aev-input !w-[140px]" value={draft.studyAttr} onChange={(e) => set('studyAttr', e.target.value)}>
                <option value="">任意</option>
                <option value="力量">力量</option>
                <option value="智力">智力</option>
                <option value="魅力">魅力</option>
                <option value="随机">随机</option>
              </select>
            </div>
            <NumberRow label="每天最多打工" hint="-1 = 不限" value={draft.maxWorkPerDay} min={-1} max={999} onChange={(v) => set('maxWorkPerDay', v)} />
            <NumberRow label="每天最多学习" hint="-1 = 不限" value={draft.maxStudyPerDay} min={-1} max={999} onChange={(v) => set('maxStudyPerDay', v)} />
            <NumberRow label="每天最多冒险" hint="-1 = 不限" value={draft.maxAdventurePerDay} min={-1} max={999} onChange={(v) => set('maxAdventurePerDay', v)} />
            <NumberRow label="探测职业数" hint="自动选岗时最多读几个职业目录" value={draft.careerProbeLimit} min={1} max={12} onChange={(v) => set('careerProbeLimit', v)} />
            <NumberRow label="固定职业 type" hint="0 = 自动" value={draft.preferCareerType} min={0} max={9999} onChange={(v) => set('preferCareerType', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">
                刷哪个
                <span className="mt-0.5 block text-[12px]" style={{ color: C.muted }}>只冒险时固定刷哪个冒险，留空=自动</span>
              </span>
              <input className="aev-input !w-[160px]" placeholder="自动" value={draft.preferAdventureName} onChange={(e) => set('preferAdventureName', e.target.value)} />
            </div>
            <NumberRow label="冒险金币估算" hint="目录不回本金时的兜底期望，0=不用" value={draft.adventureEvGoldHint} min={0} max={10000} onChange={(v) => set('adventureEvGoldHint', v)} />
            <SwitchRow label="打工自动用加成道具" hint="每趟打工开始后自动用一瓶；背包里没有就跳过" checked={draft.workItemEnabled} onChange={(v) => set('workItemEnabled', v)} />
            <SwitchRow label="学习自动用加成道具" hint="每趟学习开始后自动用一瓶；每趟限 1 杯" checked={draft.studyItemEnabled} onChange={(v) => set('studyItemEnabled', v)} />
            <NumberRow
              label="学习/打工鼓励次数"
              hint="0=不鼓励；1=开局一次；其余每 20 秒在任务中补发"
              value={draft.encourageTimes}
              min={0}
              max={10}
              onChange={(v) => setDraft((d) => ({ ...d, encourageTimes: v, encourageEnabled: v > 0 }))}
            />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">
                学习停课线
                <span className="mt-0.5 block text-[12px]" style={{ color: C.muted }}>属性优先时，打折太狠的课不排</span>
              </span>
              <select className="aev-input !w-[170px]" value={draft.studyBrake} onChange={(e) => set('studyBrake', e.target.value)}>
                <option value="none">不设线</option>
                <option value="full">只在全额时段上课</option>
                <option value="no10">一折时段停课</option>
              </select>
            </div>
            <SwitchRow label="页面规则合规链" hint="开任务前 0x96a4 门禁 + 0x96a6 上报" checked={draft.pageRulesGate} onChange={(v) => set('pageRulesGate', v)} />
            <SwitchRow label="天色不对自动召回" hint="自动或排班派出的冒险刚出发就发现天色不对时，立刻召回重新出发" checked={draft.weatherGuard} onChange={(v) => set('weatherGuard', v)} />
            <NumberRow label="任务间隔" hint="秒；一件任务做完后隔这么久再开始下一件" value={draft.shortAdvGapSeconds} min={0} max={3600} onChange={(v) => set('shortAdvGapSeconds', v)} />
            <NumberRow label="全局任务间隔" hint="秒；每件任务结算/召回后歇这么久" value={draft.taskGapSeconds} min={0} max={3600} onChange={(v) => set('taskGapSeconds', v)} />
            <NumberRow label="结算等待" hint="秒；任务时间到了之后，等几秒再去结算" value={draft.settleGraceSeconds} min={0} max={300} onChange={(v) => set('settleGraceSeconds', v)} />
            <NumberRow label="学工疲劳线" hint="分钟；到线提醒并影响规则" value={draft.payTiredMinutes} min={60} max={1440} onChange={(v) => set('payTiredMinutes', v)} />
          </Group>

          <Group title="金币与雇佣">
            <NumberRow label="金币底线" hint="金币；交学费后至少还剩这么多" value={draft.reserveGold} min={0} max={100000} onChange={(v) => set('reserveGold', v)} />
            <NumberRow label="今日可亏金币" hint="金币；超过当天不再花钱" value={draft.dailySpendCapGold} min={1} max={1000000} onChange={(v) => set('dailySpendCapGold', v)} />
            <NumberRow label="属性优先可亏金币" hint="0=不亏；超过金币底线不穿" value={draft.attrLossBudget} min={0} max={100000} onChange={(v) => set('attrLossBudget', v)} />
            <SwitchRow label="开工雇佣好友" hint="开工时雇佣一个好友，优先挑加成最高的" checked={draft.autoHireFriend} onChange={(v) => set('autoHireFriend', v)} />
            <NumberRow label="每天最多雇几次" hint="-1 = 不限" value={draft.hireMaxPerDay} min={-1} max={999} onChange={(v) => set('hireMaxPerDay', v)} />
            <NumberRow label="雇佣探测人数" hint="最多探几个好友" value={draft.hireProbeLimit} min={1} max={20} onChange={(v) => set('hireProbeLimit', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">雇佣名单模式</span>
              <select className="aev-input !w-[140px]" value={draft.hireListMode} onChange={(e) => set('hireListMode', e.target.value)}>
                <option value="wl">白名单</option>
                <option value="bl">黑名单</option>
              </select>
            </div>
            <div className="border-b py-3" style={{ borderColor: C.line }}>
              <div className="text-[15px]">雇佣名单</div>
              <div className="mt-0.5 text-[12px]" style={{ color: C.muted }}>每行一个 QQ 号；白名单只雇名单内，黑名单排除名单内</div>
              <textarea className="aev-input mt-2 min-h-[64px] w-full resize-y" value={(draft.hireList ?? []).join('\n')} onChange={(e) => set('hireList', e.target.value.split(/[\s,，]+/).map((x) => x.trim()).filter(Boolean))} />
            </div>
          </Group>

          <Group title="被好友雇走">
            <SwitchRow label="被雇走时自动召回" hint="确认被好友雇走后，进度到 71% 自动叫回来" checked={draft.recallEnabled} onChange={(v) => set('recallEnabled', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">什么时候召回</span>
              <select className="aev-input !w-[170px]" value={draft.recallMode} onChange={(e) => set('recallMode', e.target.value)}>
                <option value="best_split">拿到大头再召回</option>
                <option value="immediate">立刻召回</option>
              </select>
            </div>
            <SwitchRow label="增强识别" hint="认不出是不是被雇走时也直接按上面的时机召回，包括你亲手开的工" checked={draft.recallExternalOn} onChange={(v) => set('recallExternalOn', v)} />
            <NumberRow label="召回进度" hint="%；默认 71，0 = 关闭" value={Math.round(draft.recallAtProgress * 100)} min={0} max={100} onChange={(v) => set('recallAtProgress', v / 100)} />
            <SwitchRow label="到期发领奖" hint="到点像在 QQ 页面里一样点一下领奖" checked={draft.settleClaimOn} onChange={(v) => set('settleClaimOn', v)} />
            <NumberRow label="出窗收尾提前量" hint="分钟；原版默认 10" value={draft.windowWrapUpMinutes} min={0} max={120} onChange={(v) => set('windowWrapUpMinutes', v)} />
            <SwitchRow label="检查是否被雇佣" hint="每 10 分钟看一眼 QQ 宠物的消息，找“雇佣了你”的通知" checked={draft.hiredPollEnabled} onChange={(v) => set('hiredPollEnabled', v)} />
            <SwitchRow label="被雇佣时提醒" hint="确认被好友雇走、进度到 71% 时提醒；自动召回开着时不提醒" checked={draft.hireAlertOn} onChange={(v) => set('hireAlertOn', v)} />
          </Group>

          <Group title="照顾与补给">
            <SwitchRow label="自动照顾" hint="体力/清洁低于阈值先喂/洗" checked={draft.careEnabled} onChange={(v) => set('careEnabled', v)} />
            <SwitchRow label="饱食不足马上喂" hint="照顾检查时只要饱食没满就喂到满，不等低于体力阈值" checked={draft.feedFull} onChange={(v) => set('feedFull', v)} />
            <NumberRow label="体力低于多少就喂" hint="体力低于它先喂饱再干活" value={draft.feedThreshold} min={0} max={100} onChange={(v) => set('feedThreshold', v)} />
            <NumberRow label="清洁低于多少就洗" hint="清洁低于它先洗干净再干活" value={draft.cleanThreshold} min={0} max={100} onChange={(v) => set('cleanThreshold', v)} />
            <NumberRow label="照顾目标" hint="喂/洗到多少" value={draft.careTarget} min={1} max={100} onChange={(v) => set('careTarget', v)} />
            <NumberRow label="单轮最多照顾" hint="次" value={draft.maxCareActionsPerCycle} min={1} max={20} onChange={(v) => set('maxCareActionsPerCycle', v)} />
            <SwitchRow label="用完自动补货（饼干）" hint="饼干用完，用金币买" checked={draft.autoBuyFood} onChange={(v) => set('autoBuyFood', v)} />
            <SwitchRow label="用完自动补货（香皂）" hint="香皂用完，用金币买" checked={draft.autoBuyBath} onChange={(v) => set('autoBuyBath', v)} />
            <NumberRow label="饼干补货量" value={draft.foodRestock} min={1} max={99} onChange={(v) => set('foodRestock', v)} />
            <NumberRow label="香皂补货量" value={draft.bathRestock} min={1} max={99} onChange={(v) => set('bathRestock', v)} />
            <NumberRow label="饼干单价" hint="金币" value={draft.biscuitPrice} min={0} max={10000} onChange={(v) => set('biscuitPrice', v)} />
            <NumberRow label="香皂片单价" hint="金币" value={draft.soapPrice} min={0} max={10000} onChange={(v) => set('soapPrice', v)} />
          </Group>

          <Group title="每日白捡">
            <SwitchRow label="每日签到领食物" hint="每天领一次签到送的饼干" checked={draft.checkinEnabled} onChange={(v) => set('checkinEnabled', v)} />
            <SwitchRow label="信箱一键领取" hint="每 6 小时一键领一次信箱奖励" checked={draft.mailEnabled} onChange={(v) => set('mailEnabled', v)} />
            <SwitchRow label="自动领福袋" hint="自己名下、好友头像上，有福袋就自动领" checked={draft.coinBagEnabled} onChange={(v) => set('coinBagEnabled', v)} />
            <NumberRow label="每日领福袋上限" hint="-1 = 不限" value={draft.coinBagMaxPerDay} min={-1} max={999} onChange={(v) => set('coinBagMaxPerDay', v)} />
            <NumberRow label="福袋扫描间隔" hint="分钟；到点扫一次，不等手头任务结束" value={draft.coinBagEveryMin} min={1} max={60} onChange={(v) => set('coinBagEveryMin', v)} />
            <SwitchRow label="每日领 SVIP 礼包" hint="每天自动领取 SVIP 每日礼包" checked={draft.vipGiftEnabled} onChange={(v) => set('vipGiftEnabled', v)} />
            <SwitchRow label="每日领学习道具" hint="每天领一次免费学习道具" checked={draft.dailyItemEnabled} onChange={(v) => set('dailyItemEnabled', v)} />
            <SwitchRow label="日记点赞" hint="每天给最近几篇日记点赞" checked={draft.diaryLikeEnabled} onChange={(v) => set('diaryLikeEnabled', v)} />
            <NumberRow label="日记点赞天数" value={draft.diaryLikeTailDays} min={1} max={7} onChange={(v) => set('diaryLikeTailDays', v)} />
          </Group>

          <Group title="火花">
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">火花名单模式</span>
              <select className="aev-input !w-[140px]" value={draft.sparkListMode} onChange={(e) => set('sparkListMode', e.target.value)}>
                <option value="bl">黑名单</option>
                <option value="wl">白名单</option>
              </select>
            </div>
            <SwitchRow label="每天自动踩好友" hint="每天踩所有 QQ 宠物好友各一次，火花名单里排除的人除外" checked={draft.sparkEnabled} onChange={(v) => set('sparkEnabled', v)} />
            <SwitchRow label="回踩访客" hint="非好友访客踩了你，就自动回踩一次，每人每天一次" checked={draft.sparkReturnEnabled} onChange={(v) => set('sparkReturnEnabled', v)} />
            <SwitchRow label="火花快清零提醒" hint="待重燃且断 5 天时提醒" checked={draft.sparkRemindOn} onChange={(v) => set('sparkRemindOn', v)} />
            <SwitchRow label="今晚熄灭提醒" hint="到时间提醒今天还没互踩完的好友" checked={draft.sparkTonightOn} onChange={(v) => set('sparkTonightOn', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">今晚熄灭提醒</span>
              <input
                type="time"
                className="aev-input aev-tnum !w-[104px]"
                value={`${String(Math.floor((draft.sparkTonightAtMin ?? 1260) / 60)).padStart(2, '0')}:${String((draft.sparkTonightAtMin ?? 1260) % 60).padStart(2, '0')}`}
                onChange={(e) => {
                  const [h, m] = e.target.value.split(':').map(Number);
                  if (Number.isFinite(h) && Number.isFinite(m)) set('sparkTonightAtMin', h * 60 + m);
                }}
              />
            </div>
            <NumberRow label="每轮火花人数" value={draft.sparkPerRound} min={1} max={50} onChange={(v) => set('sparkPerRound', v)} />
            <NumberRow label="火花每日上限" hint="-1 = 不限" value={draft.sparkMaxPerDay} min={-1} max={999} onChange={(v) => set('sparkMaxPerDay', v)} />
            <div className="py-2 text-[12px]" style={{ color: C.muted }}>
              火花名单在「火花」页管理；黑名单排除、白名单只踩名单内。
            </div>
          </Group>

          <Group title="PK">
            <SwitchRow label="任务中顺带 PK" hint="主任务进行时顺手挑比自己弱的好友 PK" checked={draft.pkEnabled} onChange={(v) => set('pkEnabled', v)} />
            <SwitchRow label="PK 输了拉黑对方" hint="PK 输了就把对方移出互动范围，之后不再和他 PK" checked={draft.pkBlacklistOnLoss} onChange={(v) => set('pkBlacklistOnLoss', v)} />
            <NumberRow label="每天最多 PK" hint="-1 = 不限" value={draft.pkMaxPerDay} min={-1} max={999} onChange={(v) => set('pkMaxPerDay', v)} />
            <NumberRow label="只挑多弱的对手" hint="%；对手战力不超过我的这个比例" value={draft.pkMarginPct} min={50} max={100} onChange={(v) => set('pkMarginPct', v)} />
            <NumberRow label="PK 触发概率" hint="%；每次空闲时挑战的概率" value={draft.pkChancePercent} min={1} max={100} onChange={(v) => set('pkChancePercent', v)} />
          </Group>

          <Group title="帮好友照顾">
            <SwitchRow label="替好友喂食洗澡" hint="好友饿了脏了，用你自己的饼干和香皂帮一把" checked={draft.friendCareEnabled} onChange={(v) => set('friendCareEnabled', v)} />
            <NumberRow label="好友低于多少才帮" hint="体力或清洁低于它才出手" value={draft.friendCareFloor} min={0} max={100} onChange={(v) => set('friendCareFloor', v)} />
            <NumberRow label="每天最多帮几次" hint="喂食和洗澡合计；-1 = 不限" value={draft.friendCareMaxPerDay} min={-1} max={999} onChange={(v) => set('friendCareMaxPerDay', v)} />
            <SwitchRow label="喂完告诉对方" hint="替好友喂完，给对方发一条“我喂了你的宠物”" checked={draft.feedPushEnabled} onChange={(v) => set('feedPushEnabled', v)} />
            <SwitchRow label="好友一键照顾" hint="对需要照顾的好友用 QQ 的一键照顾，道具不够时服务器会直接扣金币" checked={draft.friendOneClickEnabled} onChange={(v) => set('friendOneClickEnabled', v)} />
            <NumberRow label="每天最多一键照顾" hint="次；-1 = 不限" value={draft.friendOneClickMaxPerDay} min={-1} max={999} onChange={(v) => set('friendOneClickMaxPerDay', v)} />
          </Group>

          <Group title="好友名单">
            <SwitchRow label="好友互动" hint="访问、踩踩、摸摸；关掉后只做自己的" checked={draft.friendEnabled} onChange={(v) => set('friendEnabled', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">互动名单模式</span>
              <select className="aev-input !w-[140px]" value={draft.friendListMode} onChange={(e) => set('friendListMode', e.target.value)}>
                <option value="bl">黑名单</option>
                <option value="wl">白名单</option>
              </select>
            </div>
            <div className="border-b py-3" style={{ borderColor: C.line }}>
              <div className="text-[15px]">互动名单</div>
              <div className="mt-0.5 text-[12px]" style={{ color: C.muted }}>每行一个 QQ 号；黑名单排除、白名单只互动名单内</div>
              <textarea
                className="aev-input mt-2 min-h-[72px] w-full resize-y"
                value={(draft.friendList ?? []).join('\n')}
                onChange={(e) => set('friendList', e.target.value.split(/[\s,，]+/).map((x) => x.trim()).filter(Boolean))}
              />
            </div>
            <NumberRow label="互动间隔" hint="分钟；0 = 每个窗口一次" value={draft.friendIntervalMinutes} min={0} max={1440} onChange={(v) => set('friendIntervalMinutes', v)} />
            <NumberRow label="每轮好友数" value={draft.friendMaxPerCycle} min={1} max={100} onChange={(v) => set('friendMaxPerCycle', v)} />
            <SwitchRow label="访问好友家" checked={draft.friendVisit} onChange={(v) => set('friendVisit', v)} />
            <SwitchRow label="踩踩" checked={draft.friendPoke} onChange={(v) => set('friendPoke', v)} />
            <SwitchRow label="自动摸好友" hint="每天把好友的宠物各摸一次，好友心情 +2" checked={draft.friendPat} onChange={(v) => set('friendPat', v)} />
            <SwitchRow label="只摸有火花的好友" hint="普通好友不摸" checked={draft.patSparkOnly} onChange={(v) => set('patSparkOnly', v)} />
            <SwitchRow label="回踩今日访客" hint="今天来踩过我的非好友也回踩" checked={draft.likeBackEnabled} onChange={(v) => set('likeBackEnabled', v)} />
            <NumberRow label="好友池刷新" hint="分钟；0=不自动刷新，仍可手动刷新" value={draft.friendRosterRefreshMinutes} min={0} max={1440} onChange={(v) => set('friendRosterRefreshMinutes', v)} />
          </Group>

          <Group title="数据与报告">
            <SwitchRow label="读任务叙事" hint="任务进行中读一次进度，主页显示在做什么" checked={draft.progressOn} onChange={(v) => set('progressOn', v)} />
            <SwitchRow label="读结算明细" hint="任务到期后读奖励明细，计入今日收益并用于判疲劳" checked={draft.settleViewOn} onChange={(v) => set('settleViewOn', v)} />
            <SwitchRow label="用实收校准收益" hint="目录不报金币时，按职业和时长用真实实收参与择优" checked={draft.learnRewardsOn} onChange={(v) => set('learnRewardsOn', v)} />
            <SwitchRow label="读属性与战力" hint="每小时读一次力量/智力/魅力" checked={draft.attrReadOn} onChange={(v) => set('attrReadOn', v)} />
            <SwitchRow label="读每日经验" hint="每小时读一次今日经验和子任务进度" checked={draft.expReadOn} onChange={(v) => set('expReadOn', v)} />
            <SwitchRow label="每日报告" hint="每天零点归档昨日报告" checked={draft.dailyReportOn} onChange={(v) => set('dailyReportOn', v)} />
          </Group>

          <Group title="外观">
            <div className="py-3 text-[12px] leading-6" style={{ color: C.muted }}>
              主题跟随 AutoSinIn 控制台；减少动效按系统设置。
            </div>
          </Group>

          <Group title="诊断与反馈">
            <SwitchRow label="关页 Webhook 通知" hint="把新提醒 POST 到 Bark/ntfy/自建地址" checked={draft.notifyWebhookEnabled} onChange={(v) => set('notifyWebhookEnabled', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">Webhook URL</span>
              <input className="aev-input !w-[240px]" placeholder="https://..." value={draft.notifyWebhookUrl ?? ''} onChange={(e) => set('notifyWebhookUrl', e.target.value)} />
            </div>
            <div className="py-3 text-[12px] leading-relaxed" style={{ color: C.muted }}>
              <div>最近动作：{pet.lastAction || '—'}</div>
              <div>最近结算：{pet.lastOutcome || '—'}</div>
              <div>最近错误：{pet.lastError || '—'}</div>
              <div>调度：{pet.scheduler.running ? '运行中' : '已停'} · 并行 {pet.scheduler.accountsInFlight}</div>
              <div>最近一轮：{pet.scheduler.lastCycleDetail || 'idle'}</div>
            </div>
          </Group>

          <Group title="关于">
            <div className="py-3 text-[12px] leading-6" style={{ color: C.muted }}>
              Autoqqpet · AutoSinIn Web 控制台 · 与腾讯无关
            </div>
          </Group>

          <ScheduleEditor schedule={schedule} catalog={pet.catalog} onRefreshCatalog={onRefreshCatalog} onChange={(next) => set('schedule', next)} />
        </div>

        {saveError && (
          <div className="mx-5 mb-1 rounded-xl px-3 py-2 text-[12px]" style={{ background: `color-mix(in srgb, ${C.danger} 10%, transparent)`, color: C.danger }}>
            保存失败：{saveError}
          </div>
        )}
        <div className="flex gap-2 border-t px-5 py-4" style={{ borderColor: C.line, background: 'var(--aev-raised)' }}>
          <button type="button" className="aev-btn aev-btn-secondary" onClick={onRun} disabled={running}>
            {running ? <RefreshCw className="h-4 w-4 animate-spin" /> : <Power className="h-4 w-4" />}
            立即巡检
          </button>
          {dirty && (
            <button type="button" className="aev-btn aev-btn-secondary" onClick={discard} disabled={saving}>
              放弃修改
            </button>
          )}
          <button
            type="button"
            className="aev-btn aev-btn-primary flex-1"
            onClick={() => {
              (document.activeElement as HTMLElement | null)?.blur();
              window.setTimeout(() => onSave(draftRef.current), 0);
            }}
            disabled={!dirty || saving}
          >
            {saving ? <RefreshCw className="h-4 w-4 animate-spin" /> : <Save className="h-4 w-4" />}
            保存策略
          </button>
        </div>
      </div>
    </div>
  );
}

// ─── 主面板 ───────────────────────────────────────

export function PetPanel({ uin }: PetPanelProps) {
  const queryClient = useQueryClient();
  const [now, setNow] = useState(Date.now());
  const [sheet, setSheet] = useState(() => new URLSearchParams(window.location.search).get('petSettings') === '1');
  const [diagOpen, setDiagOpen] = useState(() => new URLSearchParams(window.location.search).get('petDiag') === '1');
  const [scheduleOpen, setScheduleOpen] = useState(() => {
    const q = new URLSearchParams(window.location.search);
    return q.get('petSchedule') === '1' || q.get('petScheduleEdit') === '1';
  });
  const [scheduleEditing, setScheduleEditing] = useState(() => new URLSearchParams(window.location.search).get('petScheduleEdit') === '1');
  const [sparkOpen, setSparkOpen] = useState(() => new URLSearchParams(window.location.search).get('petSpark') === '1');
  const [friendCacheOpen, setFriendCacheOpen] = useState(false);
  const [aboutOpen, setAboutOpen] = useState(() => new URLSearchParams(window.location.search).get('petAbout') === '1');
  const [notifyGranted, setNotifyGranted] = useState(
    () => typeof Notification !== 'undefined' && Notification.permission === 'granted',
  );
  const notifiedRef = useRef<Set<string>>(
    new Set<string>(JSON.parse(localStorage.getItem('petNotified') ?? '[]')),
  );
  const [alertDismissed, setAlertDismissed] = useState(false);
  const [advName, setAdvName] = useState<string | null>(null);

  useEffect(() => {
    const t = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(t);
  }, []);

  const prevUin = useRef(uin);
  useEffect(() => {
    if (prevUin.current === uin) return;
    prevUin.current = uin;
    setSheet(false);
    setDiagOpen(false);
    setScheduleOpen(false);
    setScheduleEditing(false);
    setSparkOpen(false);
    setFriendCacheOpen(false);
    setAboutOpen(false);
    setAlertDismissed(false);
    setAdvName(null);
  }, [uin]);

  const petQuery = useQuery({
    queryKey: ['pet', uin],
    queryFn: () => api.petOverview(uin),
    enabled: Boolean(uin),
    refetchInterval: 8000,
    retry: false,
  });

  const applyMutation = useMutation({
    mutationFn: (config: PetConfigDto) => api.setPetConfig(uin, config),
    onMutate: async (config) => {
      await queryClient.cancelQueries({ queryKey: ['pet', uin] });
      const prev = queryClient.getQueryData<PetOverviewDto>(['pet', uin]);
      if (prev) queryClient.setQueryData(['pet', uin], { ...prev, config });
      return { prev };
    },
    onSuccess: (saved) => {
      queryClient.setQueryData<PetOverviewDto>(['pet', uin], (prev) => (
        prev ? { ...prev, config: saved } : prev
      ));
    },
    onError: (_err, _config, ctx) => {
      if (ctx?.prev) queryClient.setQueryData(['pet', uin], ctx.prev);
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: ['pet', uin] }),
  });

  const runMutation = useMutation({
    mutationFn: () => api.petRun(uin),
    onSuccess: () => {
      const key = ['pet', uin];
      const before = queryClient.getQueryData<PetOverviewDto>(key)?.lastCycleAtMs ?? 0;
      void queryClient.invalidateQueries({ queryKey: key });
      const retry = (delay: number) => {
        window.setTimeout(async () => {
          const current = queryClient.getQueryData<PetOverviewDto>(key)?.lastCycleAtMs ?? 0;
          if (current === before) {
            await queryClient.invalidateQueries({ queryKey: key });
          }
        }, delay);
      };
      retry(1500);
      retry(4000);
    },
  });

  const pet = petQuery.data;

  const look = useMemo(() => {
    if (!pet) return null;
    const cfg = pet.config;
    const pending = pet.pending;
    const remainMs = pending ? Math.max(0, pending.expectedEndAtMs - now) : 0;
    const progress =
      pending && pending.durationSec > 0
        ? Math.min(1, Math.max(0, 1 - remainMs / (pending.durationSec * 1000)))
        : null;

    if (!cfg.enabled) {
      return {
        tint: C.rest,
        mood: 'SLEEP' as Mood,
        title: '托管已暂停',
        subtitle: '已暂停，不会安排任务',
        progress: null,
        countdown: null,
        narrative: null,
        placeholder: null,
      };
    }
    if (!pet.petId) {
      return {
        tint: C.warning,
        mood: 'WORRIED' as Mood,
        title: '还没读到宠物',
        subtitle: friendlyError(pet.lastError) || '账号可能还没开通 QQ 宠物；开通后会自动继续',
        progress: null,
        countdown: null,
        narrative: null,
        placeholder: null,
      };
    }
    if (pending) {
      const external = pending.external;
      return {
        tint: C.accent,
        mood: 'BUSY' as Mood,
        title: external ? '宠物外出中' : kindDoing(pending.kind),
        subtitle: external
          ? `${kindLabel(pending.kind)}${pending.name ? `「${pending.name}」` : ''} · 不是 Autoqqpet 开的，结束后接手`
          : (pending.name || kindLabel(pending.kind)),
        progress,
        countdown: remainMs > 0 ? countdown(remainMs) : null,
        narrative: external ? null : (pending.narrative || pet.lastAction || null),
        placeholder: external ? null : '叙事稍后更新…',
      };
    }
    if (!pet.online) {
      return {
        tint: C.warning,
        mood: 'WORRIED' as Mood,
        title: 'QQ 连不上服务器',
        subtitle: '恢复后自动接着干',
        progress: null,
        countdown: null,
        narrative: null,
        placeholder: null,
      };
    }
    const wake = pet.nextWakeAtMs;
    return {
      tint: C.accent,
      mood: 'AWAKE' as Mood,
      title: '稍作休息',
      subtitle: wake > now ? `下一次 ${clock(wake)} 醒来` : '正在安排下一件事',
      progress: null,
      countdown: wake > now ? countdown(wake - now) : null,
      narrative: null,
      placeholder: null,
    };
  }, [pet, now]);

  useEffect(() => {
    if (!notifyGranted || typeof Notification === 'undefined') return;
    for (const a of pet?.alerts ?? []) {
      const key = `${a.id}|${a.incident}`;
      if (notifiedRef.current.has(key)) continue;
      notifiedRef.current.add(key);
      void (async () => {
        try {
          const reg = 'serviceWorker' in navigator ? await navigator.serviceWorker.getRegistration() : null;
          if (reg) {
            await reg.showNotification('QQ 宠物 · 提醒', { body: a.text, tag: a.id, icon: '/icon.svg' });
          } else {
            new Notification('QQ 宠物 · 提醒', { body: a.text, tag: a.id });
          }
        } catch {
          // 浏览器拒绝/不支持时静默；站内提醒仍然可见。
        }
      })();
    }
    localStorage.setItem('petNotified', JSON.stringify([...notifiedRef.current].slice(-200)));
  }, [pet?.alerts, notifyGranted]);

  if (petQuery.isLoading) {
    return (
      <div className="aevum -mx-5 -my-6 flex min-h-[320px] items-center justify-center px-5 py-6 lg:-mx-8" style={{ color: C.muted }}>
        <RefreshCw className="mr-2 h-4 w-4 animate-spin" /> 正在读取宠物面板…
      </div>
    );
  }

  if (petQuery.error || !pet || !look) {
    return (
      <div className="aevum -mx-5 -my-6 min-h-[320px] px-5 py-6 lg:-mx-8">
        <div className="aev-card p-6 text-[13px]" style={{ color: C.muted }}>
          宠物模块不可用：{petQuery.error instanceof Error ? petQuery.error.message : '未知错误'}
        </div>
      </div>
    );
  }

  const cfg = pet.config;
  const scheduleCfg = cfg.schedule ?? { enabled: false, wrap: 'loop', steps: [], rules: [] };
  const pending = pet.pending;
  const customSchedule = scheduleCfg.enabled && scheduleCfg.steps.some((s) => s.enabled);
  const onlyAdventure = !customSchedule && !cfg.workEnabled && !cfg.studyEnabled && cfg.adventureEnabled;
  const mode: 'auto' | 'only' | 'custom' = customSchedule ? 'custom' : onlyAdventure ? 'only' : 'auto';
  const goalKey = cfg.goal === 'POINTS' ? 'points' : cfg.goal === 'ATTR' ? 'attr' : 'gold';
  const attr = cfg.balancedStudy ? '均衡' : cfg.studyAttr || '任意';
  const name = pet.petName || pet.nickname || greeting();
  const remainMs = pending ? Math.max(0, pending.expectedEndAtMs - now) : 0;
  const advValue = advName ?? cfg.preferAdventureName;

  const enableNotify = async () => {
    if (typeof Notification === 'undefined') return;
    const p = await Notification.requestPermission();
    setNotifyGranted(p === 'granted');
  };

  const unblockPk = async (target?: string) => {
    await api.petUnblockPk(pet.uin, target);
    await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
  };
  const dismissAlert = async (id: string) => {
    await api.petDismissAlert(pet.uin, id);
    await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
  };
  const pokeSpark = async (target: string) => {
    await api.petPokeSpark(pet.uin, target);
    await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
  };
  const pausePet = async (minutes: number) => {
    await api.petPause(pet.uin, minutes, minutes === 0 ? '' : '手动暂停');
    await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
  };
  const pokeSparkMany = async (uins: string[]) => {
    if (uins.length === 0) return;
    await api.petPokeSparkBatch(pet.uin, uins);
    await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
  };
  const toggleSparkBlacklist = (uin: string, blocked: boolean) => {
    const list = pet.config.sparkBlacklist ?? [];
    apply({ sparkBlacklist: blocked ? [...new Set([...list, uin])] : list.filter((u) => u !== uin) });
  };
  const setSparkBlacklist = (list: string[]) => {
    apply({ sparkBlacklist: [...new Set(list.map((x) => x.trim()).filter(Boolean))].slice(0, 500) });
  };
  const apply = (patch: Partial<PetConfigDto>) => {
    applyMutation.mutate({ ...cfg, ...patch });
  };
  const saveSchedule = async (next: PetScheduleDto) => {
    await applyMutation.mutateAsync({ ...pet.config, schedule: next });
  };
  const refreshCatalog = async () => {
    await api.petRefreshCatalog(pet.uin);
    await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
  };

  const modeOptions = [
    { key: 'auto' as const, label: '最优调度' },
    { key: 'only' as const, label: '只冒险' },
    { key: 'custom' as const, label: '排班', disabled: scheduleCfg.steps.length === 0 },
  ];
  const modeDetail =
    mode === 'custom'
      ? '按你排好的顺序做，做完一步进下一步。'
      : mode === 'only'
        ? '不学习、不打工，只刷冒险；刷哪个在下面选。'
        : '按下面选的目标算出今天的最优安排，每做完一趟重新算。';

  const goalOptions = [
    { key: 'gold' as const, label: '金币优先' },
    { key: 'points' as const, label: '工分优先' },
    { key: 'attr' as const, label: '属性优先' },
  ];
  const goalDetail =
    goalKey === 'gold'
      ? '今天以攒金币为主，冒险金币也算在内。'
      : goalKey === 'points'
        ? '今天以攒工分为主，但最终金币不能比早上少；按当时折扣算净亏钱的工不排。'
        : '今天以练属性为主，但最终金币不能比早上少。';

  let alert: { tint: string; title: string; body: string; actionLabel?: string; onAction?: () => void } | null = null;
  if (!cfg.enabled) {
    alert = {
      tint: C.rest,
      title: '托管已暂停',
      body: '开启后它会按下面的方式自己干活。',
      actionLabel: '开启托管',
      onAction: () => apply({ enabled: true }),
    };
  } else if (pending?.external === true && !alertDismissed) {
    alert = {
      tint: C.care,
      title: '疑似被好友雇佣',
      body: `${pending.kindCn}「${pending.name || pending.storyId.slice(0, 12)}」正在外面，结束后服务端会接手。`,
      actionLabel: '知道了',
      onAction: () => setAlertDismissed(true),
    };
  } else if ((pet.alerts ?? []).length > 0 && !alertDismissed) {
    const first = pet.alerts[0];
    alert = {
      tint: first.level === 'action' ? C.warning : C.accent,
      title: '提醒',
      body: first.text,
      actionLabel: '查看',
      onAction: () => setDiagOpen(true),
    };
  } else if (pet.lastError && !alertDismissed) {
    alert = {
      tint: C.danger,
      title: '需要你看一眼',
      body: friendlyError(pet.lastError),
      actionLabel: '划掉',
      onAction: () => setAlertDismissed(true),
    };
  } else if (!pet.online) {
    alert = {
      tint: C.warning,
      title: 'QQ 连不上服务器',
      body: '长连接未就绪。若已过登录时效，请在账号页重新登录。',
      actionLabel: '刷新',
      onAction: () => petQuery.refetch(),
    };
  }

  const metrics = [
    { key: 'hunger', label: '体力', value: pet.hunger, max: 100, tint: C.work, Icon: Zap, unit: '' },
    { key: 'clean', label: '清洁', value: pet.clean, max: 100, tint: C.adventure, Icon: Droplets, unit: '' },
    { key: 'feel', label: '心情', value: pet.feel, max: 100, tint: C.care, Icon: Smile, unit: '' },
    { key: 'gold', label: '金币', value: pet.gold, max: null, tint: C.warning, Icon: Coins, unit: '' },
    { key: 'total', label: '综合', value: pet.total, max: null, tint: C.accent, Icon: Sparkles, unit: '' },
  ] as const;

  const sparkUnpoked = (pet.sparkRoster ?? []).filter(
    (s) => !s.pokedToday && !(pet.config.sparkBlacklist ?? []).includes(s.uin),
  ).length;
  const hasSnapshot = pet.petId !== '';
  const studyWorkMin = (pet.minutes.study ?? 0) + (pet.minutes.work ?? 0);
  const adventureMin = pet.minutes.adventure ?? 0;
  const busyTotal = Math.max(1, studyWorkMin + adventureMin);
  const rewards = Object.entries(pet.rewards);
  const earningsHero =
    goalKey === 'gold'
      ? Math.round(pet.gold - pet.goldStart)
      : goalKey === 'points'
        ? rewards.filter(([k]) => k.includes('工分')).reduce((a, [, v]) => a + v, 0)
        : rewards.filter(([k]) => ['力量', '智力', '魅力'].includes(k)).reduce((a, [, v]) => a + v, 0);
  const heroLabel = goalKey === 'gold' ? '金币' : goalKey === 'points' ? '工分' : attr === '均衡' ? '属性' : attr;

  const timeline = [...pet.timeline].reverse().slice(0, 30);

  return (
    <div className="aevum -mx-5 -my-6 min-h-full px-5 py-5 lg:-mx-8">
      <div className="mx-auto w-full max-w-[600px]">
        {/* 顶部 */}
        <div className="flex min-h-[56px] items-center justify-between">
          <div>
            <div className="aev-section-label" style={{ padding: 0 }}>
              AUTOQQPET
            </div>
            <div className="mt-0.5 text-[17px] font-semibold leading-6" style={{ color: C.ink }}>
              {name}
            </div>
          </div>
          <div className="flex items-center gap-1">
            <button type="button" onClick={() => { setScheduleEditing(false); setScheduleOpen(true); }} className="rounded-full px-2.5 py-2 text-[12px]" style={{ background: C.sunken, color: C.ink }}>
              排班
            </button>
            <button type="button" onClick={() => setSparkOpen(true)} className="rounded-full px-2.5 py-2 text-[12px]" style={{ background: C.sunken, color: C.ink }}>
              火花
            </button>
            <button type="button" onClick={() => setAboutOpen(true)} className="rounded-full px-2.5 py-2 text-[12px]" style={{ background: C.sunken, color: C.ink }}>
              关于
            </button>
            <button
              type="button"
              onClick={() => setSheet(true)}
              className="grid h-11 w-11 place-items-center rounded-full"
              style={{ background: C.sunken, color: C.ink }}
              aria-label="设置"
            >
              <SlidersHorizontal className="h-[18px] w-[18px]" />
            </button>
          </div>
        </div>

        {/* 舞台 */}
        <div className="aev-stage mt-4">
          <div className="relative flex h-[250px] items-center justify-center">
            <div
              className="aev-glow absolute h-[280px] w-[280px] rounded-full"
              style={{ background: `radial-gradient(circle, color-mix(in srgb, ${look.tint} 22%, transparent) 0%, transparent 68%)` }}
            />
            <Ring progress={look.progress} tint={look.tint} />
            <PetGlyph mood={look.mood} tint={look.tint} />
          </div>
          <div className="text-center">
            <h2 className="text-[30px] font-bold leading-[38px]" style={{ color: C.ink }}>
              {look.title}
            </h2>
            <p className="mx-auto mt-1 max-w-[460px] text-[15px] leading-[22px]" style={{ color: C.muted }}>
              {look.subtitle}
            </p>
            {look.narrative ? (
              <p className="mx-auto mt-2 max-w-[460px] px-4 text-[13px] italic leading-5" style={{ color: look.tint }}>
                “{look.narrative}”
              </p>
            ) : look.placeholder ? (
              <p className="mt-2 px-4 text-[13px] italic" style={{ color: C.faint }}>
                {look.placeholder}
              </p>
            ) : null}
            {look.countdown && (
              <div className="aev-tnum mt-3 text-[44px] font-semibold leading-[48px]" style={{ color: look.tint }}>
                {look.countdown}
              </div>
            )}
          </div>

          <div className="mt-4 flex items-center gap-2 rounded-2xl px-3 py-2" style={{ background: C.sunken }}>
            <span
              className="h-2 w-2 shrink-0 rounded-full"
              style={{
                background: cfg.enabled && pet.online ? C.success : cfg.enabled ? C.warning : C.rest,
                boxShadow: `0 0 0 4px color-mix(in srgb, ${cfg.enabled && pet.online ? C.success : cfg.enabled ? C.warning : C.rest} 18%, transparent)`,
              }}
            />
            <span className="min-w-0 flex-1 truncate text-[13px]" style={{ color: C.muted }}>
              {pet.online ? '长连接在线' : '长连接离线'}
              {pet.scheduler.running ? ' · 调度运行中' : ' · 调度已停'}
              {pet.nextWakeAtMs > now ? ` · 下次 ${clock(pet.nextWakeAtMs)}` : ''}
            </span>
            <button type="button" onClick={() => setDiagOpen(true)} className="text-[13px] font-medium" style={{ color: C.accent }}>
              诊断
            </button>
          </div>
        </div>

        <SectionLabel>快捷操作</SectionLabel>
        <div className="grid grid-cols-3 gap-2">
          <button
            type="button"
            onClick={() => setSparkOpen(true)}
            className="rounded-[20px] px-3 py-3 text-left"
            style={{ background: C.surface, border: `1px solid ${C.line}` }}
          >
            <span className="block text-[13px] font-medium">火花补踩</span>
            <span className="mt-0.5 block text-[11px]" style={{ color: C.muted }}>
              {sparkUnpoked > 0 ? `${sparkUnpoked} 人待补` : '已全部完成'}
            </span>
          </button>
          <button
            type="button"
            onClick={() => setDiagOpen(true)}
            className="rounded-[20px] px-3 py-3 text-left"
            style={{ background: C.surface, border: `1px solid ${C.line}` }}
          >
            <span className="block text-[13px] font-medium">PK 拉黑</span>
            <span className="mt-0.5 block text-[11px]" style={{ color: C.muted }}>
              {(pet.pkExcludedUins ?? []).length > 0 ? `${pet.pkExcludedUins.length} 人可解除` : '暂无拉黑'}
            </span>
          </button>
          <button
            type="button"
            onClick={() => setDiagOpen(true)}
            className="rounded-[20px] px-3 py-3 text-left"
            style={{ background: C.surface, border: `1px solid ${C.line}` }}
          >
            <span className="block text-[13px] font-medium">提醒</span>
            <span className="mt-0.5 block text-[11px]" style={{ color: C.muted }}>
              {(pet.alerts ?? []).length > 0 ? `${pet.alerts.length} 条待看` : '暂无提醒'}
            </span>
          </button>
        </div>

        {alert && (
          <AlertStrip
            tint={alert.tint}
            title={alert.title}
            body={alert.body}
            actionLabel={alert.actionLabel}
            onAction={alert.onAction}
          />
        )}

        {/* 托管总开关 */}
        <button
          type="button"
          onClick={() => apply({ enabled: !cfg.enabled })}
          disabled={applyMutation.isPending}
          className="mt-4 flex min-h-[72px] w-full items-center gap-3 rounded-[28px] p-3 text-left"
          style={{
            background: cfg.enabled ? C.accent : C.surface,
            border: `1px solid ${cfg.enabled ? 'transparent' : C.line}`,
            color: cfg.enabled ? 'var(--aev-on-accent)' : C.ink,
          }}
          aria-pressed={cfg.enabled}
        >
          <span className="min-w-0 flex-1 px-2">
            <span className="block text-[17px] font-semibold">{cfg.enabled ? '托管中' : '开启托管'}</span>
            <span className="mt-0.5 block text-[13px] opacity-80">
              {cfg.enabled ? '服务端按下面的方式自己干活' : '它会按下面的方式自己干活'}
            </span>
          </span>
          <span
            className="grid h-12 w-12 shrink-0 place-items-center rounded-full"
            style={{
              background: cfg.enabled ? 'var(--aev-on-accent)' : C.accent,
              color: cfg.enabled ? C.accent : 'var(--aev-on-accent)',
            }}
          >
            {cfg.enabled ? <Check className="h-5 w-5" /> : <Power className="h-5 w-5" />}
          </span>
        </button>

        {/* 怎么干活 */}
        <SectionLabel>怎么干活</SectionLabel>
        <Segmented
          options={modeOptions}
          value={mode}
          onChange={(v) => {
            if (v === 'custom') {
              if (scheduleCfg.steps.length === 0) return;
              apply({ schedule: { ...scheduleCfg, enabled: true } });
              return;
            }
            apply(
              v === 'only'
                ? {
                    schedule: { ...scheduleCfg, enabled: false },
                    workEnabled: false,
                    studyEnabled: false,
                    adventureEnabled: true,
                  }
                : {
                    schedule: { ...scheduleCfg, enabled: false },
                    workEnabled: true,
                    studyEnabled: true,
                    adventureEnabled: true,
                  },
            );
          }}
        />
        <div className="px-1 pt-2 text-[13px] leading-5" style={{ color: C.muted }}>
          {modeDetail}
        </div>
        {scheduleCfg.steps.length === 0 && (
          <div className="px-1 pt-1 text-[12px]" style={{ color: C.faint }}>
            还没有排班步骤：在设置 → 排班里添加。
          </div>
        )}

        {/* 目标/属性/冒险 */}
        {mode === 'auto' ? (
          <>
            <SectionLabel>优先什么</SectionLabel>
            <Segmented
              options={goalOptions}
              value={goalKey as 'gold' | 'points' | 'attr'}
              onChange={(v) => apply({ goal: v === 'points' ? 'POINTS' : v === 'attr' ? 'ATTR' : 'GOLD' })}
            />
            <div className="px-1 pt-2 text-[13px] leading-5" style={{ color: C.muted }}>
              {goalDetail}
            </div>
            {goalKey === 'attr' && (
              <>
                <SectionLabel>练什么</SectionLabel>
                <Segmented
                  options={[
                    { key: '任意', label: '任意' },
                    { key: '力量', label: '力量' },
                    { key: '智力', label: '智力' },
                    { key: '魅力', label: '魅力' },
                    { key: '均衡', label: '均衡' },
                  ]}
                  value={attr}
                  onChange={(v) =>
                    apply({
                      balancedStudy: v === '均衡',
                      studyAttr: v === '均衡' || v === '任意' ? '' : v,
                    })
                  }
                />
              </>
            )}
          </>
        ) : mode === 'only' ? (
          <>
            <SectionLabel>刷哪个</SectionLabel>
            <div className="flex gap-2">
              <input
                className="aev-input"
                value={advValue}
                placeholder="自动（留空）"
                onChange={(e) => setAdvName(e.target.value)}
                onBlur={() => {
                  if (advValue !== cfg.preferAdventureName) apply({ preferAdventureName: advValue.trim() });
                }}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') {
                    apply({ preferAdventureName: advValue.trim() });
                    (e.target as HTMLInputElement).blur();
                  }
                }}
              />
            </div>
          </>
        ) : (
          <>
            <SectionLabel trailing={<button type="button" onClick={() => { setScheduleEditing(true); setScheduleOpen(true); }} className="text-[13px]" style={{ color: C.accent }}>编辑排班</button>}>
              排班
            </SectionLabel>
            <div className="aev-card px-4 py-2">
              {scheduleCfg.steps.map((step, i) => {
                const count = (pet.scheduleStepCount ?? {})[step.id] ?? 0;
                const mins = (pet.scheduleStepMinutes ?? {})[step.id] ?? 0;
                const active = i === (pet.scheduleCursor ?? 0) && !pet.scheduleFinished;
                const goalText = step.goal === 'minutes' ? `${step.n} 分钟` : step.goal === 'forever' ? '无限' : `${step.n} 次`;
                return (
                  <div key={step.id} className="flex items-center gap-2 border-b py-2.5 last:border-b-0" style={{ borderColor: C.line, opacity: step.enabled ? 1 : 0.45 }}>
                    <span className="aev-tnum w-5 text-[12px]" style={{ color: C.muted }}>{i + 1}</span>
                    <span className="text-[14px] font-medium">{kindLabel(step.kind)}</span>
                    <span className="min-w-0 flex-1 truncate text-[12px]" style={{ color: C.muted }}>
                      {goalText} · 已 {count} 次 / {mins} 分
                    </span>
                    {active && (
                      <span className="aev-pill" style={{ background: `color-mix(in srgb, ${C.accent} 14%, transparent)`, color: C.accent }}>
                        当前
                      </span>
                    )}
                    {pet.scheduleFinished && i === 0 && (
                      <span className="aev-pill" style={{ background: C.sunken, color: C.muted }}>已结束</span>
                    )}
                  </div>
                );
              })}
            </div>
            <div className="px-1 pt-2 text-[13px]" style={{ color: C.muted }}>
              第 {(pet.scheduleRound ?? 0) + 1} 轮 · {pet.scheduleFinished ? '今日已结束' : '按顺序执行'}
            </div>
          </>
        )}

        {/* 宠物数值 */}
        <SectionLabel trailing={<span className="text-[13px]" style={{ color: C.muted }}>{pet.day}</span>}>宠物</SectionLabel>
        <div className="grid grid-cols-2 gap-2">
          {metrics.map(({ key, label, value, max, tint, Icon, unit }) => (
            <div key={key} className="rounded-[22px] px-4 py-3.5" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
              <div className="flex items-center gap-1.5">
                <Icon className="h-4 w-4" style={{ color: tint }} />
                <span className="text-[13px]" style={{ color: C.muted }}>
                  {label}
                </span>
              </div>
              <div className="aev-tnum mt-1.5 text-[24px] font-semibold leading-7" style={{ color: C.ink }}>
                {hasSnapshot ? metric(value) : '—'}
                {hasSnapshot ? unit : ''}
              </div>
              {max != null && hasSnapshot && (
                <div className="mt-2 h-1 w-full overflow-hidden rounded-full" style={{ background: C.sunken }}>
                  <div className="h-full rounded-full" style={{ width: `${Math.max(0, Math.min(100, value))}%`, background: tint }} />
                </div>
              )}
            </div>
          ))}
        </div>

        {/* 属性与经验 */}
        {(pet.strength > 0 || pet.intel > 0 || pet.charm > 0 || pet.expCap > 0) && (
          <>
            <SectionLabel trailing={<span className="text-[13px]" style={{ color: C.muted }}>战力 {pet.strength + pet.intel + pet.charm}</span>}>
              属性与经验
            </SectionLabel>
            <div className="aev-card px-4 py-4">
              <div className="grid grid-cols-4 gap-2">
                {[
                  ['力量', pet.strength, C.study],
                  ['智力', pet.intel, C.accent],
                  ['魅力', pet.charm, C.care],
                  ['战力', pet.strength + pet.intel + pet.charm, C.warning],
                ].map(([label, value, tint]) => (
                  <div key={String(label)} className="rounded-2xl px-2 py-2.5 text-center" style={{ background: C.sunken }}>
                    <div className="text-[11px] font-medium" style={{ color: C.muted }}>
                      {label}
                    </div>
                    <div className="aev-tnum mt-0.5 text-[15px] font-semibold" style={{ color: String(tint) }}>
                      {value}
                    </div>
                  </div>
                ))}
              </div>
              {pet.expCap > 0 && (
                <div className="mt-4">
                  <div className="flex items-end justify-between">
                    <span className="text-[13px]" style={{ color: C.muted }}>
                      今日经验
                    </span>
                    <span className="aev-tnum text-[15px] font-semibold">
                      {pet.expToday} / {pet.expCap}
                    </span>
                  </div>
                  <div className="mt-2 h-1.5 w-full overflow-hidden rounded-full" style={{ background: C.sunken }}>
                    <div
                      className="h-full rounded-full"
                      style={{ width: `${Math.max(0, Math.min(100, (pet.expToday / pet.expCap) * 100))}%`, background: C.accent }}
                    />
                  </div>
                </div>
              )}
            </div>
          </>
        )}

        {/* 今日收益 */}
        {(pet.goldStart > 0 || rewards.length > 0) && (
          <>
            <SectionLabel trailing={<span className="text-[13px]" style={{ color: C.muted }}>现有 {Math.round(pet.gold)} 金币</span>}>
              今日收益
            </SectionLabel>
            <div className="aev-card px-4 py-4">
              <div className="flex items-end gap-1">
                <span className="text-[44px] font-semibold leading-[48px]" style={{ color: earningsHero >= 0 ? C.success : C.danger }}>
                  {earningsHero >= 0 ? '+' : '−'}
                </span>
                <span className="aev-tnum text-[44px] font-semibold leading-[48px]" style={{ color: earningsHero >= 0 ? C.success : C.danger }}>
                  {Math.abs(earningsHero)}
                </span>
                <span className="pb-2 text-[13px]" style={{ color: C.muted }}>
                  {heroLabel}
                </span>
              </div>
              <div className="mt-1 text-[13px]" style={{ color: C.muted }}>
                {pet.goldStart > 0 ? `今早 ${Math.round(pet.goldStart)} 起步` : '从今天第一次心跳算起'}
              </div>
              {rewards.filter(([k]) => !['心情', '体力', '清洁', '心情值', '体力值', '清洁值'].includes(k)).length > 0 && (
                <div className="mt-3 flex flex-wrap gap-1.5">
                  {rewards
                    .filter(([k]) => !['心情', '体力', '清洁', '心情值', '体力值', '清洁值'].includes(k))
                    .map(([k, v]) => (
                      <span key={k} className="aev-pill" style={{ background: C.sunken, color: C.ink }}>
                        {k} <span className="aev-tnum">+{v}</span>
                      </span>
                    ))}
                </div>
              )}
            </div>
          </>
        )}

        {/* 今天 */}
        <SectionLabel trailing={pet.fatigueMinutes >= 480 ? <span className="aev-pill" style={{ background: `color-mix(in srgb, ${C.care} 14%, transparent)`, color: C.care }}>学工已疲劳</span> : undefined}>
          今天
        </SectionLabel>
        <div className="aev-card px-4 py-4">
          <div className="grid grid-cols-3 gap-2">
            {([
              { label: '学习', value: pet.todayStudy, tint: C.study, Icon: BookOpen },
              { label: '打工', value: pet.todayWork, tint: C.work, Icon: Briefcase },
              { label: '冒险', value: pet.todayAdventure, tint: C.adventure, Icon: Compass },
            ] as const).map(({ label, value, tint, Icon }) => (
              <div key={label}>
                <div className="flex items-center gap-1">
                  <Icon className="h-[15px] w-[15px]" style={{ color: tint }} />
                  <span className="text-[13px]" style={{ color: C.muted }}>
                    {label}
                  </span>
                </div>
                <div className="aev-tnum mt-1 text-[24px] font-semibold leading-7" style={{ color: C.ink }}>
                  {value}
                  <span className="ml-0.5 text-[13px] font-normal" style={{ color: C.muted }}>
                    次
                  </span>
                </div>
              </div>
            ))}
          </div>
          <div className="mt-4">
            {studyWorkMin <= 0 && adventureMin <= 0 ? (
              <div className="text-[13px]" style={{ color: C.muted }}>
                今天还没有完成的任务
              </div>
            ) : (
              <>
                <div className="flex h-2 w-full overflow-hidden rounded-full" style={{ background: C.sunken }}>
                  {studyWorkMin > 0 && <div style={{ width: `${(studyWorkMin / busyTotal) * 100}%`, background: C.accent }} />}
                  {adventureMin > 0 && <div style={{ width: `${(adventureMin / busyTotal) * 100}%`, background: C.adventure }} />}
                </div>
                <div className="mt-2 flex justify-between text-[13px]" style={{ color: C.muted }}>
                  <span>学工 {durationMinutes(studyWorkMin)}</span>
                  <span>冒险 {durationMinutes(adventureMin)}</span>
                </div>
              </>
            )}
          </div>
        </div>

        {/* 昨日 */}
        {pet.yesterday && (
          <>
            <SectionLabel trailing={<span className="text-[13px]" style={{ color: C.muted }}>{pet.yesterday.day}</span>}>昨日</SectionLabel>
            <div className="aev-card px-4 py-4">
              <div className="flex items-end justify-between gap-2">
                <div className="text-[15px] font-semibold">{pet.yesterday.summary || '昨天在休息'}</div>
                <div className="aev-tnum text-[15px] font-semibold" style={{ color: pet.yesterday.goldDelta >= 0 ? C.success : C.danger }}>
                  {pet.yesterday.goldDelta >= 0 ? '+' : ''}{pet.yesterday.goldDelta} 金币
                </div>
              </div>
              <div className="mt-1 text-[13px]" style={{ color: C.muted }}>
                学习 {pet.yesterday.study} 次 · 打工 {pet.yesterday.work} 次 · 冒险 {pet.yesterday.adventure} 次
                {pet.yesterday.pk > 0 ? ` · PK ${pet.yesterday.pkWin}胜${pet.yesterday.pkLoss}负` : ''}
              </div>
            </div>
          </>
        )}

        {/* 时间线 */}
        <SectionLabel>时间线</SectionLabel>
        <div className="aev-card overflow-hidden py-2">
          {timeline.length === 0 ? (
            <div className="flex flex-col items-center px-4 py-8">
              <PetGlyph mood="SLEEP" tint={C.faint} size={84} />
              <div className="mt-2 text-[15px] font-semibold">今天还没开工</div>
              <div className="text-[13px]" style={{ color: C.muted }}>
                开工后每一件事都会记在这里。
              </div>
            </div>
          ) : (
            timeline.map((e, i) => {
              const live =
                i === 0 &&
                pending != null &&
                pending.kind === e.kind &&
                (!e.name || e.name === pending.name) &&
                remainMs > 0;
              return <TimelineRow key={`${e.atMs}-${i}`} event={e} live={live} last={i === timeline.length - 1} />;
            })
          )}
        </div>

        <div className="pb-8 pt-10 text-center text-[13px]" style={{ color: C.muted }}>
          Autoqqpet · 协议迁移版
        </div>
      </div>

      {scheduleOpen && (
        <ScheduleSheet
          pet={pet}
          onClose={() => setScheduleOpen(false)}
          startEditing={scheduleEditing}
          onSaveSchedule={saveSchedule}
          onRefreshCatalog={refreshCatalog}
        />
      )}
      {friendCacheOpen && (
        <FriendCacheSheet
          pet={pet}
          onClose={() => setFriendCacheOpen(false)}
          onSaved={() => queryClient.invalidateQueries({ queryKey: ['pet-friends', pet.uin] })}
        />
      )}
      {sparkOpen && (
        <SparkSheet
          pet={pet}
          onClose={() => setSparkOpen(false)}
          onPoke={pokeSpark}
          onToggleBlacklist={toggleSparkBlacklist}
          onSetBlacklist={setSparkBlacklist}
          onOpenFriendCache={() => setFriendCacheOpen(true)}
          onPokeMany={pokeSparkMany}
        />
      )}
      {aboutOpen && (
        <AboutSheet
          pet={pet}
          onClose={() => setAboutOpen(false)}
          notifyGranted={notifyGranted}
          onEnableNotify={enableNotify}
          onPause={pausePet}
        />
      )}

      {diagOpen && (
        <DiagnosticsSheet
          pet={pet}
          onClose={() => setDiagOpen(false)}
          onUnblock={unblockPk}
          onDismissAlert={dismissAlert}
          notifyGranted={notifyGranted}
          onEnableNotify={enableNotify}
        />
      )}

      {sheet && (
        <SettingsSheet
          pet={pet}
          onClose={() => setSheet(false)}
          saving={applyMutation.isPending}
          onSave={(next) => {
            applyMutation.mutate(next, { onSuccess: () => setSheet(false) });
          }}
          onRun={() => runMutation.mutate()}
          running={runMutation.isPending}
          saveError={applyMutation.error instanceof Error ? applyMutation.error.message : applyMutation.error ? String(applyMutation.error) : undefined}
          onRefreshCatalog={refreshCatalog}
        />
      )}
    </div>
  );
}

function TimelineRow({ event, live, last }: { event: PetTimelineEventDto; live: boolean; last: boolean }) {
  const tint = kindTint(event.kind);
  const Icon = kindIcon(event.kind);
  return (
    <div className="flex items-center gap-2 px-4">
      <span className="aev-tnum w-11 shrink-0 text-[13px]" style={{ color: C.muted }}>
        {clock(event.atMs)}
      </span>
      <span className="relative flex w-9 shrink-0 justify-center self-stretch">
        {!last && <span className="absolute bottom-0 top-[30px] w-px" style={{ background: C.line }} />}
        <span className="mt-1 grid h-[30px] w-[30px] place-items-center rounded-full" style={{ background: `color-mix(in srgb, ${tint} 14%, transparent)` }}>
          <Icon className="h-3.5 w-3.5" style={{ color: tint }} />
        </span>
      </span>
      <div className="min-w-0 flex-1 py-3">
        <div className="flex items-center gap-2">
          <span className="text-[15px] font-semibold" style={{ color: C.ink }}>
            {kindLabel(event.kind)}
            {event.name && event.name !== kindLabel(event.kind) ? ` · ${event.name}` : ''}
          </span>
          {live && (
            <span className="aev-pill" style={{ background: `color-mix(in srgb, ${tint} 14%, transparent)`, color: tint }}>
              进行中
            </span>
          )}
        </div>
        <div className="text-[13px]" style={{ color: C.muted }}>
          {event.seconds > 0 ? durationSeconds(event.seconds) : event.note || '—'}
        </div>
      </div>
    </div>
  );
}

// ─── 诊断 / 日报 ─────────────────────────────────

function ReportCard({ title, report }: { title: string; report: PetDayReportDto }) {
  const stats = [
    { label: '学习', value: `${report.study} 次`, sub: durationMinutes(report.studyMinutes) },
    { label: '打工', value: `${report.work} 次`, sub: durationMinutes(report.workMinutes) },
    { label: '冒险', value: `${report.adventure} 次`, sub: durationMinutes(report.adventureMinutes) },
    { label: 'PK', value: `${report.pk} 场`, sub: `${report.pkWin} 胜 ${report.pkLoss} 负` },
    { label: '雇佣', value: `${report.hires} 次`, sub: '' },
    { label: '代照顾', value: `${report.friendCare + report.oneClick} 次`, sub: `一键 ${report.oneClick}` },
    { label: '福袋', value: `${report.coinBags} 轮`, sub: `火花 ${report.sparks}` },
    { label: '召回', value: `${report.recalls} 次`, sub: `错误 ${report.errors}` },
  ];
  return (
    <section className="pt-4">
      <div className="aev-section-label px-1 pb-2">{title}</div>
      <div className="rounded-[22px] px-4 py-4" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
        <div className="flex items-end justify-between gap-2">
          <div className="text-[15px] font-semibold">{report.summary || '这一天基本在休息'}</div>
          <div className="aev-tnum text-[20px] font-semibold" style={{ color: report.goldDelta >= 0 ? C.success : C.danger }}>
            {report.goldDelta >= 0 ? '+' : ''}{report.goldDelta}
          </div>
        </div>
        <div className="mt-1 text-[12px]" style={{ color: C.muted }}>
          {report.day} · 金币 {report.goldStart} → {report.goldEnd} · 疲劳 {report.fatigueMinutes} 分
        </div>
        <div className="mt-3 grid grid-cols-2 gap-2">
          {stats.map((s) => (
            <div key={s.label} className="rounded-xl px-3 py-2" style={{ background: C.sunken }}>
              <div className="text-[11px]" style={{ color: C.muted }}>{s.label}</div>
              <div className="aev-tnum text-[14px] font-semibold">{s.value}</div>
              {s.sub && <div className="text-[11px]" style={{ color: C.muted }}>{s.sub}</div>}
            </div>
          ))}
        </div>
        {Object.keys(report.rewards ?? {}).length > 0 && (
          <div className="mt-3 flex flex-wrap gap-1.5">
            {Object.entries(report.rewards).map(([k, v]) => (
              <span key={k} className="aev-pill" style={{ background: C.sunken, color: C.ink }}>
                {k} <span className="aev-tnum">+{v}</span>
              </span>
            ))}
          </div>
        )}
      </div>
    </section>
  );
}

function DiagnosticsSheet({
  pet,
  onClose,
  onUnblock,
  onDismissAlert,
  notifyGranted,
  onEnableNotify,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  onUnblock: (target?: string) => void;
  onDismissAlert: (id: string) => void;
  notifyGranted: boolean;
  onEnableNotify: () => void;
}) {
  const runsQuery = useQuery({
    queryKey: ['pet-runs', pet.uin],
    queryFn: () => api.runs(pet.uin, 60),
    staleTime: 5000,
  });
  const petRuns = (runsQuery.data ?? []).filter((r) => r.taskKey.startsWith('pet'));
  const history = (pet.rewardHistory ?? []).slice(-120);
  const keyOrder = Array.from(new Set(history.map((p) => p.key)))
    .map((key) => {
      const points = history.filter((p) => p.key === key);
      return { key, points: points.slice(-24), last: points[points.length - 1]?.atMs ?? 0 };
    })
    .sort((a, b) => b.last - a.last)
    .slice(0, 6);
  const curveMax = Math.max(1, ...history.map((p) => p.goldAvg));
  const curveMin = Math.min(...history.map((p) => p.goldAvg), curveMax);
  const palette = [C.accent, C.care, C.work, C.warning, C.danger, C.adventure];
  const series = keyOrder.map((group, gi) => ({
    ...group,
    color: palette[gi % palette.length],
    lastGold: group.points[group.points.length - 1]?.goldAvg ?? 0,
    points: group.points
      .map((p, i) => {
        const x = group.points.length <= 1 ? 0 : (i / (group.points.length - 1)) * 300;
        const y = 70 - ((p.goldAvg - curveMin) / Math.max(1, curveMax - curveMin)) * 60;
        return `${x.toFixed(1)},${y.toFixed(1)}`;
      })
      .join(' '),
  }));
  return (
    <div className="fixed inset-0 z-50 flex justify-end" style={{ background: 'rgba(10,10,14,0.45)' }} onClick={onClose}>
      <div
        className="aev-sheet flex h-full w-full max-w-[460px] flex-col"
        style={{ background: 'var(--aev-raised)', borderRadius: '32px 0 0 32px' }}
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between border-b px-5 py-4" style={{ borderColor: C.line }}>
          <div>
            <div className="text-[24px] font-bold leading-8">诊断</div>
            <div className="text-[12px]" style={{ color: C.muted }}>
              今日/昨日日报 · 调度 · 流水
            </div>
          </div>
          <div className="flex items-center gap-2">
            {!notifyGranted && (
              <button type="button" onClick={onEnableNotify} className="rounded-full px-2.5 py-1.5 text-[12px]" style={{ background: C.sunken, color: C.accent }}>
                开启通知
              </button>
            )}
            <button
              type="button"
              onClick={onClose}
            className="grid h-10 w-10 place-items-center rounded-full"
            style={{ background: C.sunken, color: C.muted }}
              aria-label="关闭诊断"
            >
              <X className="h-4 w-4" />
            </button>
          </div>
        </div>

        <div className="aev-tnum flex-1 overflow-y-auto px-5 pb-10">
          {(pet.alerts ?? []).length > 0 && (
            <section className="pt-4">
              <div className="aev-section-label px-1 pb-2">提醒</div>
              <div className="space-y-2">
                {pet.alerts.map((a) => (
                  <div key={a.id} className="flex items-start gap-2 rounded-2xl px-3 py-2.5" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
                    <span className="mt-1 h-2 w-2 shrink-0 rounded-full" style={{ background: a.level === 'action' ? C.danger : C.accent }} />
                    <div className="min-w-0 flex-1">
                      <div className="text-[13px]">{a.text}</div>
                      <div className="text-[11px]" style={{ color: C.faint }}>{clock(a.atMs)}</div>
                    </div>
                    <button type="button" className="rounded-full p-1" style={{ background: C.sunken, color: C.muted }} onClick={() => onDismissAlert(a.id)} aria-label="划掉提醒">
                      <X className="h-3.5 w-3.5" />
                    </button>
                  </div>
                ))}
              </div>
            </section>
          )}
          {pet.report ? <ReportCard title="今日" report={pet.report} /> : (
            <div className="pt-4 text-[13px]" style={{ color: C.muted }}>今日日报尚未生成</div>
          )}
          {pet.yesterday && <ReportCard title="昨日" report={pet.yesterday} />}

          {(pet.reports ?? []).length > 0 && (
            <section className="pt-5">
              <div className="aev-section-label px-1 pb-2">最近 7 天</div>
              <div className="rounded-[22px] px-4 py-3" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
                {(pet.reports ?? []).slice(-7).map((r) => {
                  const max = Math.max(1, ...(pet.reports ?? []).slice(-7).map((x) => Math.abs(x.goldDelta)));
                  const width = Math.max(4, Math.round((Math.abs(r.goldDelta) / max) * 100));
                  return (
                    <div key={r.day} className="flex items-center gap-2 py-1.5 text-[12px]">
                      <span className="aev-tnum w-[70px]" style={{ color: C.muted }}>{r.day.slice(5)}</span>
                      <span className="aev-tnum w-10" style={{ color: C.muted }}>{r.study + r.work + r.adventure} 次</span>
                      <div className="h-2 flex-1 overflow-hidden rounded-full" style={{ background: C.sunken }}>
                        <div className="h-full rounded-full" style={{ width: `${width}%`, background: r.goldDelta >= 0 ? C.success : C.danger }} />
                      </div>
                      <span className="aev-tnum w-12 text-right" style={{ color: r.goldDelta >= 0 ? C.success : C.danger }}>
                        {r.goldDelta >= 0 ? '+' : ''}{r.goldDelta}
                      </span>
                    </div>
                  );
                })}
              </div>
            </section>
          )}

          <section className="pt-5">
            <div className="aev-section-label px-1 pb-2">调度</div>
            <div className="rounded-[22px] px-4 py-3 text-[13px]" style={{ background: C.surface, border: `1px solid ${C.line}`, color: C.muted }}>
              <div>调度器：{pet.scheduler.running ? '运行中' : '已停'} · 并行 {pet.scheduler.accountsInFlight}</div>
              <div>长连接：{pet.online ? '在线' : '离线'} · {pet.dailyWindow || pet.windowStage || '无窗口'}</div>
              <div>下一轮：{pet.nextWakeAtMs > 0 ? clock(pet.nextWakeAtMs) : '—'} · 最近：{pet.scheduler.lastCycleDetail || 'idle'}</div>
              <div>最近动作：{pet.lastAction || '—'}</div>
              <div>最近结算：{pet.lastOutcome || '—'}</div>
              <div style={{ color: pet.lastError ? C.danger : C.muted }}>最近错误：{pet.lastError ? friendlyError(pet.lastError) : '—'}</div>
            </div>
          </section>

          <section className="pt-5">
            <div className="aev-section-label px-1 pb-2">计数</div>
            <div className="flex flex-wrap gap-1.5">
              {Object.entries(pet.counters).map(([k, v]) => (
                <span key={k} className="aev-pill" style={{ background: C.sunken, color: C.ink }}>
                  {k} <span className="aev-tnum">{v}</span>
                </span>
              ))}
              {Object.keys(pet.counters).length === 0 && (
                <span className="text-[13px]" style={{ color: C.muted }}>今天还没有计数</span>
              )}
            </div>
          </section>

          <section className="pt-5">
            <div className="aev-section-label px-1 pb-2">PK</div>
            <div className="rounded-[22px] px-4 py-3" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
              <div className="flex items-end justify-between">
                <div>
                  <div className="text-[12px]" style={{ color: C.muted }}>今日胜率</div>
                  <div className="aev-tnum text-[24px] font-semibold">{pet.report.pkWinRate ?? 0}%</div>
                </div>
                <div className="text-right text-[12px]" style={{ color: C.muted }}>
                  {pet.report.pkWin ?? 0} 胜 / {pet.report.pkLoss ?? 0} 负
                </div>
              </div>
              {(pet.pkHistory ?? []).slice(-8).reverse().map((r) => (
                <div key={`${r.uin}-${r.atMs}`} className="mt-2 flex items-center gap-2 border-t pt-2 text-[12px]" style={{ borderColor: C.line }}>
                  <span className="aev-pill" style={{ background: r.won ? `color-mix(in srgb, ${C.success} 14%, transparent)` : `color-mix(in srgb, ${C.danger} 14%, transparent)`, color: r.won ? C.success : C.danger }}>
                    {r.won == null ? '?' : r.won ? '胜' : '负'}
                  </span>
                  <span className="min-w-0 flex-1 truncate">{r.name || r.uin}</span>
                  <span className="aev-tnum" style={{ color: C.muted }}>{r.power}</span>
                  <span className="aev-tnum" style={{ color: C.faint }}>{clock(r.atMs)}</span>
                </div>
              ))}
              {(pet.pkHistory ?? []).length === 0 && <div className="mt-2 text-[12px]" style={{ color: C.muted }}>还没有 PK 记录</div>}
              {(pet.pkExcludedUins ?? []).length > 0 && (
                <div className="mt-3 border-t pt-2" style={{ borderColor: C.line }}>
                  <div className="text-[12px]" style={{ color: C.muted }}>已拉黑 {pet.pkExcludedUins.length} 人</div>
                  <div className="mt-1 flex flex-wrap gap-1.5">
                    {pet.pkExcludedUins.map((u) => (
                      <button key={u} type="button" className="aev-pill" style={{ background: C.sunken, color: C.ink }} onClick={() => onUnblock(u)}>
                        {u} · 解除
                      </button>
                    ))}
                  </div>
                  <button type="button" className="mt-2 text-[12px]" style={{ color: C.accent }} onClick={() => onUnblock()}>
                    清空名单
                  </button>
                </div>
              )}
            </div>
          </section>

          {Object.keys(pet.learned ?? {}).length > 0 && (
            <section className="pt-5">
              <div className="aev-section-label px-1 pb-2">收益学习</div>
              <div className="rounded-[22px] px-4 py-2 text-[12px]" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
                {Object.entries(pet.learned ?? {}).sort((a, b) => b[1].count - a[1].count).slice(0, 8).map(([k, s]) => (
                  <div key={k} className="flex items-center gap-2 border-b py-1.5 last:border-b-0" style={{ borderColor: C.line }}>
                    <span className="aev-tnum w-12">{k}</span>
                    <span style={{ color: C.muted }}>×{s.count}</span>
                    <span className="ml-auto" style={{ color: C.muted }}>
                      金 {s.count > 0 ? Math.round(s.gold / s.count) : 0} · 分 {s.count > 0 ? Math.round(s.points / s.count) : 0}
                    </span>
                  </div>
                ))}
              </div>
            </section>
          )}

          {history.length > 0 && (
            <section className="pt-5">
              <div className="aev-section-label px-1 pb-2">收益曲线</div>
              <div className="rounded-[22px] px-4 py-3" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
                <svg viewBox="0 0 300 80" className="h-[92px] w-full" preserveAspectRatio="none">
                  {series.map((s) => (
                    <polyline
                      key={s.key}
                      points={s.points}
                      fill="none"
                      stroke={s.color}
                      strokeWidth="2"
                      vectorEffect="non-scaling-stroke"
                    />
                  ))}
                </svg>
                <div className="mt-1 flex flex-wrap gap-1.5 text-[10px]" style={{ color: C.muted }}>
                  {series.map((s) => (
                    <span key={s.key} className="inline-flex items-center gap-1">
                      <span className="h-1.5 w-3 rounded-full" style={{ background: s.color }} />
                      {s.key.startsWith('adv:') ? `冒险·${s.key.slice(4)}` : s.key} 金{s.lastGold}
                    </span>
                  ))}
                </div>
                <div className="mt-1 text-[11px]" style={{ color: C.faint }}>
                  最近 {history.length} 个学习点 · 按 key 分线
                </div>
              </div>
            </section>
          )}

          <section className="pt-5">
            <div className="aev-section-label px-1 pb-2">时间线</div>
            <div className="rounded-[22px] py-1" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
              {[...pet.timeline].reverse().slice(0, 20).map((e, i) => (
                <div key={`${e.atMs}-${i}`} className="flex items-center gap-2 border-b px-3 py-2 last:border-b-0" style={{ borderColor: C.line }}>
                  <span className="aev-tnum w-10 text-[12px]" style={{ color: C.muted }}>{clock(e.atMs)}</span>
                  <span className="text-[13px] font-medium">{kindLabel(e.kind)}</span>
                  <span className="min-w-0 flex-1 truncate text-[12px]" style={{ color: C.muted }}>
                    {e.name || e.note || '—'}
                  </span>
                  <span className="aev-tnum text-[11px]" style={{ color: C.faint }}>
                    {e.seconds > 0 ? durationSeconds(e.seconds) : ''}
                  </span>
                </div>
              ))}
              {pet.timeline.length === 0 && (
                <div className="px-3 py-4">
                  <div className="text-[13px] font-semibold">今天还没开工</div>
                  <div className="mt-1 text-[12px]" style={{ color: C.muted }}>开工后每一件事都会记在这里。</div>
                </div>
              )}
            </div>
          </section>

          <section className="pt-5">
            <div className="aev-section-label px-1 pb-2">宠物流水</div>
            <div className="rounded-[22px] py-1" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
              {petRuns.slice(0, 20).map((r) => (
                <div key={r.id} className="border-b px-3 py-2 last:border-b-0" style={{ borderColor: C.line }}>
                  <div className="flex items-center gap-2">
                    <span className="text-[12px] font-medium">{r.taskKey}</span>
                    <span className="aev-pill" style={{ background: r.ok ? `color-mix(in srgb, ${C.success} 14%, transparent)` : `color-mix(in srgb, ${C.danger} 14%, transparent)`, color: r.ok ? C.success : C.danger }}>
                      {r.ok ? 'OK' : r.pending ? 'PENDING' : 'FAILED'}
                    </span>
                    <span className="aev-tnum ml-auto text-[11px]" style={{ color: C.faint }}>{clock(r.createdAt)}</span>
                  </div>
                  <div className="mt-0.5 truncate text-[12px]" style={{ color: C.muted }}>{r.detail}</div>
                </div>
              ))}
              {petRuns.length === 0 && <div className="px-3 py-4 text-[13px]" style={{ color: C.muted }}>暂无宠物流水</div>}
            </div>
          </section>
        </div>
      </div>
    </div>
  );
}

// ─── 排班 / 火花 / 关于 页面 ─────────────────────────────

function scheduleGoalText(step: PetScheduleStepDto): string {
  if (step.goal === 'forever') return '一直循环';
  if (step.goal === 'minutes') return durationText(step.n);
  return `${step.n} 次`;
}

function durationText(minutes: number): string {
  if (minutes <= 0) return '0 分';
  if (minutes < 60) return `${minutes} 分`;
  if (minutes % 60 === 0) return `${minutes / 60} 小时`;
  return `${minutes / 60} 小时 ${minutes % 60} 分`;
}

function scheduleGroupText(step: PetScheduleStepDto): string {
  if (step.kind === 'work') return step.groupName || (step.career > 0 ? `type=${step.career}` : '任意职业');
  if (step.kind === 'study') return step.attr || '任意属性';
  return '冒险';
}

function scheduleItemText(step: PetScheduleStepDto): string {
  return step.itemName || '自动选最划算的';
}


function ScheduleSheet({
  pet,
  onClose,
  startEditing,
  onSaveSchedule,
  onRefreshCatalog,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  startEditing: boolean;
  onSaveSchedule: (next: PetScheduleDto) => Promise<void>;
  onRefreshCatalog: () => Promise<void>;
}) {
  const initial = pet.config.schedule ?? { enabled: false, wrap: 'loop', steps: [], rules: [] };
  const [editing, setEditing] = useState(startEditing);
  const [draft, setDraft] = useState<PetScheduleDto>(initial);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const dirty = editing && JSON.stringify(draft) !== JSON.stringify(pet.config.schedule);

  useEffect(() => {
    if (!editing) setDraft(pet.config.schedule ?? { enabled: false, wrap: 'loop', steps: [], rules: [] });
  }, [pet.config.schedule, editing]);

  useEffect(() => {
    const w = window as unknown as { __petDirty?: boolean };
    w.__petDirty = dirty;
    return () => {
      w.__petDirty = false;
    };
  }, [dirty]);

  useEffect(() => {
    if (!dirty) return;
    const handler = (e: BeforeUnloadEvent) => {
      e.preventDefault();
      e.returnValue = '';
    };
    window.addEventListener('beforeunload', handler);
    return () => window.removeEventListener('beforeunload', handler);
  }, [dirty]);

  const beginEdit = () => {
    setDraft(pet.config.schedule ?? { enabled: false, wrap: 'loop', steps: [], rules: [] });
    setError('');
    setEditing(true);
  };
  const close = () => {
    if (dirty && !window.confirm('有未保存的排班修改，确定放弃并关闭？')) return;
    onClose();
  };

  const save = async () => {
    setSaving(true);
    setError('');
    try {
      await onSaveSchedule(draft);
      setEditing(false);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSaving(false);
    }
  };

  if (editing) {
    return (
      <SheetFrame title="编辑排班" subtitle="按顺序做，做完一步进下一步。" onClose={close}>
        <div className="flex-1 overflow-y-auto px-5 pb-6">
          <ScheduleEditor schedule={draft} catalog={pet.catalog} onRefreshCatalog={onRefreshCatalog} onChange={setDraft} />
        </div>
        {error && (
          <div className="mx-5 mb-2 rounded-xl px-3 py-2 text-[12px]" style={{ background: `color-mix(in srgb, ${C.danger} 10%, transparent)`, color: C.danger }}>
            保存失败：{error}
          </div>
        )}
        <div className="flex gap-2 border-t px-5 py-4" style={{ borderColor: C.line, background: 'var(--aev-raised)' }}>
          <button
            type="button"
            className="aev-btn aev-btn-secondary"
            onClick={() => {
              if (dirty && !window.confirm('放弃未保存的排班修改？')) return;
              setEditing(false);
            }}
          >
            取消
          </button>
          <button
            type="button"
            className="aev-btn aev-btn-primary flex-1"
            onClick={save}
            disabled={saving || !dirty}
          >
            {saving ? <RefreshCw className="h-4 w-4 animate-spin" /> : <Save className="h-4 w-4" />}
            保存排班
          </button>
        </div>
      </SheetFrame>
    );
  }

  const schedule = pet.config.schedule ?? { enabled: false, wrap: 'loop', steps: [], rules: [] };
  const steps = schedule.steps ?? [];
  const rules = schedule.rules ?? [];
  const savePatch = async (patch: Partial<PetScheduleDto>) => {
    setSaving(true);
    setError('');
    try {
      await onSaveSchedule({ ...schedule, ...patch });
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSaving(false);
    }
  };
  return (
    <SheetFrame title="排班" subtitle="按顺序做，做完一步进下一步。" onClose={close}>
      <div className="flex-1 overflow-y-auto px-5 pb-10">
        <div className="mt-3 rounded-[22px] px-4 py-4" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          <div className="text-[15px] font-semibold">{schedule.enabled ? '正在按排班干活' : '排班未启用'}</div>
          <div className="mt-1 text-[12px]" style={{ color: C.muted }}>
            {schedule.enabled ? '主页「怎么干活」选的是排班。' : `现在按「${pet.config.usePlanner ? '最优调度' : '只冒险'}」干活。`}
          </div>
          {!schedule.enabled && steps.length > 0 && (
            <button
              type="button"
              className="aev-btn aev-btn-secondary mt-3"
              onClick={() => savePatch({ enabled: true })}
              disabled={saving}
            >
              改用排班干活
            </button>
          )}
        </div>

        <div className="aev-section-label px-1 pb-2 pt-5">跑完一轮后</div>
        <div className="grid grid-cols-2 gap-2">
          {[
            { key: 'loop', label: '回到第一步继续' },
            { key: 'stop', label: '停下来等明天' },
          ].map((o) => (
            <button
              key={o.key}
              type="button"
              onClick={() => savePatch({ wrap: o.key })}
              disabled={saving || schedule.wrap === o.key}
              className="rounded-[16px] px-3 py-2 text-[13px] font-medium"
              style={{
                background: schedule.wrap === o.key ? `color-mix(in srgb, ${C.accent} 14%, transparent)` : C.surface,
                color: schedule.wrap === o.key ? C.accent : C.ink,
                border: `1px solid ${schedule.wrap === o.key ? C.accent : C.line}`,
              }}
            >
              {o.label}
            </button>
          ))}
        </div>

        <div className="flex items-end justify-between pb-2 pt-5">
          <div>
            <div className="aev-section-label px-1">步骤 · {steps.length}</div>
            {!pet.scheduleFinished && steps.length > 0 && (
              <div className="mt-0.5 px-1 text-[11px]" style={{ color: C.accent }}>
                第 {Math.min(pet.scheduleCursor + 1, steps.length)} 步进行中
              </div>
            )}
          </div>
          <button type="button" className="pb-0.5 text-[13px] font-medium" style={{ color: C.accent }} onClick={beginEdit}>
            编辑排班
          </button>
        </div>

        {error && (
          <div className="mb-2 rounded-xl px-3 py-2 text-[12px]" style={{ background: `color-mix(in srgb, ${C.danger} 10%, transparent)`, color: C.danger }}>
            保存失败：{error}
          </div>
        )}

        {steps.length === 0 && (
          <div className="rounded-[22px] px-4 py-5" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            <div className="text-center">
              <div className="text-[15px] font-semibold">还没有排班</div>
              <div className="mt-1 text-[12px]" style={{ color: C.muted }}>从一个模板开始，再按需要改。</div>
            </div>
            <div className="mt-4 grid grid-cols-1 gap-2">
              {SCHEDULE_TEMPLATES.map((tpl) => (
                <button
                  key={tpl.name}
                  type="button"
                  onClick={() => {
                    setDraft({ ...schedule, enabled: true, steps: tpl.steps });
                    setEditing(true);
                  }}
                  className="rounded-[16px] px-3 py-2 text-left"
                  style={{ background: C.sunken, border: `1px solid ${C.line}` }}
                >
                  <div className="text-[13px] font-medium">{tpl.name}</div>
                  <div className="mt-0.5 text-[11px]" style={{ color: C.muted }}>{tpl.blurb}</div>
                </button>
              ))}
            </div>
          </div>
        )}

        {steps.map((step, i) => {
          const count = (pet.scheduleStepCount ?? {})[step.id] ?? 0;
          const mins = (pet.scheduleStepMinutes ?? {})[step.id] ?? 0;
          const active = i === pet.scheduleCursor && !pet.scheduleFinished;
          const done = step.goal === 'minutes' ? mins : count;
          return (
            <div
              key={step.id}
              className="mt-2 rounded-[20px] px-4 py-3"
              style={{ background: C.surface, border: `1px solid ${active ? C.accent : C.line}`, opacity: step.enabled ? 1 : 0.5 }}
            >
              <div className="flex items-start gap-2">
                <span className="aev-tnum mt-0.5 text-[12px]" style={{ color: C.muted }}>{i + 1}</span>
                <div className="min-w-0 flex-1">
                  <div className="truncate text-[13px] font-medium">
                    {kindLabel(step.kind)} · {scheduleGroupText(step)}
                  </div>
                  <div className="mt-0.5 truncate text-[12px]" style={{ color: C.muted }}>
                    {scheduleItemText(step)} · {scheduleGoalText(step)}
                  </div>
                </div>
                {active ? (
                  <span className="aev-pill shrink-0" style={{ background: `color-mix(in srgb, ${C.accent} 14%, transparent)`, color: C.accent }}>进行中</span>
                ) : !step.enabled ? (
                  <span className="aev-pill shrink-0" style={{ background: C.sunken, color: C.muted }}>已禁用</span>
                ) : null}
              </div>
              <div className="mt-1 text-[12px]" style={{ color: C.muted }}>
                {step.goal === 'forever'
                  ? `已 ${count} 次`
                  : step.goal === 'minutes'
                    ? `${mins}/${step.n} 分钟`
                    : `${count}/${step.n} 次`}
              </div>
              {step.goal !== 'forever' && step.n > 0 && (done > 0 || active) && (
                <div className="mt-2 h-1 w-full overflow-hidden rounded-full" style={{ background: C.sunken }}>
                  <div
                    className="h-full rounded-full"
                    style={{ width: `${Math.max(0, Math.min(100, (done / step.n) * 100))}%`, background: active ? C.accent : C.muted }}
                  />
                </div>
              )}
            </div>
          );
        })}

        {rules.length > 0 && (
          <>
            <div className="aev-section-label px-1 pb-2 pt-5">例外规则</div>
            {rules.map((r) => (
              <div key={r.id} className="flex items-center gap-2 border-b py-2 text-[12px]" style={{ borderColor: C.line }}>
                <span>{ruleSentenceText(r)}</span>
              </div>
            ))}
          </>
        )}
      </div>
    </SheetFrame>
  );
}

function SparkSheet({
  pet,
  onClose,
  onPoke,
  onToggleBlacklist,
  onSetBlacklist,
  onOpenFriendCache,
  onPokeMany,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  onPoke: (uin: string) => void;
  onToggleBlacklist: (uin: string, blocked: boolean) => void;
  onSetBlacklist: (list: string[]) => void;
  onOpenFriendCache: () => void;
  onPokeMany: (uins: string[]) => void;
}) {
  const roster = pet.sparkRoster ?? [];
  const urgent = roster.filter((s) => s.stage === 'REKINDLE' && s.gapDays >= 5);
  const tonight = roster.filter((s) => s.stage === 'LIT' && !s.pokedToday);
  const pokedToday = new Set([...(pet.sparkPokedToday ?? []), ...roster.filter((s) => s.pokedToday).map((s) => s.uin)]);
  const blacklist = new Set(pet.config.sparkBlacklist ?? []);
  const sparkWhite = pet.config.sparkListMode === 'wl';
  const [blacklistText, setBlacklistText] = useState((pet.config.sparkBlacklist ?? []).join('\n'));
  const [blacklistMsg, setBlacklistMsg] = useState('');
  const [historyQuery, setHistoryQuery] = useState('');
  const [historyOnlyRisk, setHistoryOnlyRisk] = useState(false);
  useEffect(() => {
    setBlacklistText((pet.config.sparkBlacklist ?? []).join('\n'));
  }, [pet.config.sparkBlacklist?.join(',')]);
  const friendsQuery = useQuery({
    queryKey: ['pet-friends', pet.uin],
    queryFn: () => api.petFriends(pet.uin),
    staleTime: 60_000,
    retry: false,
  });
  const refreshFriends = async () => {
    await api.petFriends(pet.uin, true);
    await friendsQuery.refetch();
  };
  const nicknamePool = useMemo(() => {
    const map = new Map<string, { uin: string; nick: string }>();
    for (const f of friendsQuery.data ?? []) map.set(f.uin, { uin: f.uin, nick: f.nick });
    for (const s of roster) map.set(s.uin, { uin: s.uin, nick: s.nick });
    return [...map.values()];
  }, [friendsQuery.data, roster]);
  const groups = [...new Set((friendsQuery.data ?? []).map((f) => f.group).filter(Boolean))];
  const [groupFilter, setGroupFilter] = useState('');
  const groupFriends = (friendsQuery.data ?? []).filter((f) => groupFilter !== '' && f.group === groupFilter);
  const groupPokeTargets = groupFriends.filter((f) => !blacklist.has(f.uin) && !pokedToday.has(f.uin)).map((f) => f.uin);

  const historyRows = (pet.sparkFriendHistory ?? [])
    .filter((h) => !historyOnlyRisk || h.atRisk)
    .filter((h) => {
      const q = historyQuery.trim().toLowerCase();
      return q === '' || h.nick.toLowerCase().includes(q) || h.uin.includes(q);
    })
    .reverse();
  return (
    <SheetFrame title="火花" subtitle={`名册 ${roster.length} 人 · 今日已踩 ${pokedToday.size}`} onClose={onClose}>
      <div className="flex-1 overflow-y-auto px-5 pb-10">
        {urgent.length > 0 && (
          <div className="mt-3 rounded-[20px] px-4 py-3 text-[13px]" style={{ background: `color-mix(in srgb, ${C.danger} 10%, transparent)`, color: C.danger }}>
            快断了：{urgent.slice(0, 3).map((s) => `${s.nick || s.uin}(${s.gapDays}天)`).join('、')}
          </div>
        )}
        {tonight.length > 0 && (
          <div className="mt-2 rounded-[20px] px-4 py-3 text-[13px]" style={{ background: C.surface, border: `1px solid ${C.line}`, color: C.ink }}>
            今晚还没互踩：{tonight.slice(0, 3).map((s) => s.nick || s.uin).join('、')}
            {tonight.length > 3 ? ` 等 ${tonight.length} 人` : ''}
          </div>
        )}
        {(pet.sparkHistory ?? []).length > 0 && (
          <div className="mt-3 rounded-[20px] px-4 py-2" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            <div className="pb-1 text-[12px]" style={{ color: C.muted }}>最近 7 天</div>
            {(pet.sparkHistory ?? []).slice(-7).map((d) => (
              <div key={d.day} className="flex items-center gap-2 py-1 text-[11px]">
                <span className="aev-tnum w-[64px]" style={{ color: C.muted }}>{d.day.slice(5)}</span>
                <span>已踩 {d.poked}/{d.roster}</span>
                {d.atRisk > 0 && <span style={{ color: C.danger }}>断火 {d.atRisk}</span>}
              </div>
            ))}
          </div>
        )}

        <div className="mt-3 rounded-[20px] px-4 py-2" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          <div className="flex items-center justify-between pb-1">
            <span className="text-[12px]" style={{ color: C.danger }}>好友断火历史</span>
            <div className="flex items-center gap-2">
              <button
                type="button"
                className="rounded-full px-2 py-1 text-[11px]"
                style={{ background: C.sunken, color: C.ink }}
                disabled={historyRows.length === 0}
                onClick={() => {
                  const header = ['day', 'uin', 'nick', 'stage', 'days', 'gapDays', 'pokedToday', 'atRisk'];
                  const esc = (v: string | number | boolean) => `"${String(v).replace(/"/g, '""')}"`;
                  const lines = [header.join(','), ...historyRows.map((h) => [h.day, h.uin, h.nick, h.stage, h.days, h.gapDays, h.pokedToday, h.atRisk].map(esc).join(','))];
                  const blob = new Blob(['\ufeff' + lines.join('\n')], { type: 'text/csv;charset=utf-8' });
                  const url = URL.createObjectURL(blob);
                  const a = document.createElement('a');
                  a.href = url;
                  a.download = `pet-spark-history-${pet.uin}.csv`;
                  a.click();
                  URL.revokeObjectURL(url);
                }}
              >
                导出 CSV
              </button>
              <label className="flex items-center gap-1 text-[11px]" style={{ color: C.muted }}>
                <input type="checkbox" checked={historyOnlyRisk} onChange={(e) => setHistoryOnlyRisk(e.target.checked)} />
                仅断火
              </label>
            </div>
          </div>
          <input
            className="aev-input mb-2 !py-1.5 text-[12px]"
            placeholder="搜昵称或 QQ 号"
            value={historyQuery}
            onChange={(e) => setHistoryQuery(e.target.value)}
          />
          {historyRows.map((h) => (
            <div key={`${h.day}-${h.uin}`} className="flex items-center gap-2 border-t py-1 text-[11px]" style={{ borderColor: C.line }}>
              <span className="aev-tnum w-[64px]" style={{ color: C.muted }}>{h.day.slice(5)}</span>
              <span className="min-w-0 flex-1 truncate">{h.nick || h.uin}</span>
              <span style={{ color: h.atRisk ? C.danger : C.muted }}>
                {h.atRisk ? (h.gapDays >= 0 ? `${h.gapDays} 天` : '待重燃') : (h.pokedToday ? '已踩' : '未踩')}
              </span>
            </div>
          ))}
          {historyRows.length === 0 && (
            <div className="py-2 text-[11px]" style={{ color: C.muted }}>没有匹配的记录</div>
          )}
        </div>

        <div className="mt-3 rounded-[20px] px-4 py-3" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          <div className="flex items-center justify-between">
            <span className="text-[13px] font-medium">{sparkWhite ? '批量白名单' : '批量黑名单'}</span>
            <button
              type="button"
              className="rounded-full px-2 py-1 text-[11px]"
              style={{ background: C.sunken, color: C.ink }}
              onClick={onOpenFriendCache}
            >
              好友备注/分组
            </button>
            <button
              type="button"
              className="rounded-full px-2 py-1 text-[11px]"
              style={{ background: C.sunken, color: C.ink }}
              onClick={refreshFriends}
            >
              刷新好友池
            </button>
            <span className="text-[11px]" style={{ color: C.muted }}>{blacklist.size} 人</span>
          </div>
          <textarea
            className="aev-input mt-2 min-h-[72px] w-full resize-y"
            placeholder="每行一个 QQ 号或昵称，也可用空格/逗号分隔"
            value={blacklistText}
            onChange={(e) => setBlacklistText(e.target.value)}
          />
          <div className="mt-1 text-[11px]" style={{ color: blacklistMsg.startsWith('已匹配') && !blacklistMsg.includes('未找到') ? C.success : C.muted }}>
            {blacklistMsg || `昵称按好友池（${nicknamePool.length} 人）匹配；缓存于 ${pet.friendRosterAtMs > 0 ? clock(pet.friendRosterAtMs) : '尚未缓存'}。`}
          </div>
          <div className="mt-2 flex items-center gap-2">
            <button
              type="button"
              className="aev-btn aev-btn-secondary"
              onClick={() => {
                const tokens = blacklistText.split(/[\s,，;]+/).map((x) => x.trim()).filter(Boolean);
                const resolved: string[] = [];
                const missing: string[] = [];
                for (const token of tokens) {
                  if (/^\d+$/.test(token)) {
                    resolved.push(token);
                    continue;
                  }
                  const hits = nicknamePool.filter((s) => s.nick === token || s.nick.includes(token));
                  if (hits.length === 0) missing.push(token);
                  else hits.forEach((s) => resolved.push(s.uin));
                }
                const merged = [...new Set(resolved)];
                onSetBlacklist(merged);
                setBlacklistText(merged.join('\n'));
                setBlacklistMsg(
                  `已匹配 ${merged.length} 人` + (missing.length > 0 ? `；未找到昵称：${missing.slice(0, 5).join('、')}` : ''),
                );
              }}
            >
              {sparkWhite ? '保存白名单' : '保存黑名单'}
            </button>
            <button
              type="button"
              className="text-[12px]"
              style={{ color: C.muted }}
              onClick={() => {
                setBlacklistText('');
                onSetBlacklist([]);
              }}
            >
              清空名单
            </button>
          </div>
        </div>

        {groups.length > 0 && (
          <div className="mt-3 rounded-[20px] px-4 py-3" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            <div className="flex items-center gap-2">
              <span className="text-[13px] font-medium">按分组批量</span>
              <select className="aev-input !w-[130px] !py-1" value={groupFilter} onChange={(e) => setGroupFilter(e.target.value)}>
                <option value="">选择分组</option>
                {groups.map((g) => <option key={g} value={g}>{g}</option>)}
              </select>
            </div>
            {groupFilter !== '' && (
              <div className="mt-2 flex flex-wrap items-center gap-2 text-[12px]">
                <span style={{ color: C.muted }}>{groupFriends.length} 人</span>
                <button type="button" className="rounded-full px-2 py-1" style={{ background: C.sunken, color: C.ink }} onClick={() => onPokeMany(groupPokeTargets)} disabled={groupPokeTargets.length === 0}>
                  本组补踩
                </button>
                <button type="button" className="rounded-full px-2 py-1" style={{ background: `color-mix(in srgb, ${C.danger} 12%, transparent)`, color: C.danger }} onClick={() => onSetBlacklist([...blacklist, ...groupFriends.map((f) => f.uin)])}>
                  {sparkWhite ? '本组加入名单' : '本组拉黑'}
                </button>
                <button type="button" className="rounded-full px-2 py-1" style={{ background: C.sunken, color: C.muted }} onClick={() => onSetBlacklist([...blacklist].filter((u) => !groupFriends.some((f) => f.uin === u)))}>
                  {sparkWhite ? '本组移出名单' : '本组解除'}
                </button>
              </div>
            )}
          </div>
        )}

        <div className="mt-3 rounded-[22px] py-1" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          {roster.map((s) => (
            <div key={s.uin} className="flex items-center gap-2 border-b px-3 py-2.5 last:border-b-0" style={{ borderColor: C.line }}>
              <span className="aev-pill" style={{ background: C.sunken, color: s.stage === 'LIT' ? C.accent : s.stage === 'REKINDLE' ? C.danger : C.muted }}>
                {s.stage === 'LIT' ? '亮' : s.stage === 'REKINDLE' ? '待燃' : s.stage === 'UNLIT' ? '未点亮' : '?'}
              </span>
              <div className="min-w-0 flex-1">
                <div className="truncate text-[13px] font-medium">{s.nick || s.uin}</div>
                <div className="text-[11px]" style={{ color: C.muted }}>
                  连 {s.days} 天{s.gapDays >= 0 ? ` · ${s.gapDays} 天没互踩` : ''}{s.pokedToday ? ' · 今日已踩' : ''}
                </div>
              </div>
              {blacklist.has(s.uin) ? (
                <button type="button" className="rounded-full px-2.5 py-1 text-[12px]" style={{ background: `color-mix(in srgb, ${C.danger} 12%, transparent)`, color: C.danger }} onClick={() => onToggleBlacklist(s.uin, false)}>
                  {sparkWhite ? '移出名单' : '解除拉黑'}
                </button>
              ) : s.pokedToday ? (
                <span className="text-[12px]" style={{ color: C.success }}>已踩</span>
              ) : (
                <button type="button" className="rounded-full px-2.5 py-1 text-[12px]" style={{ background: C.sunken, color: C.ink }} onClick={() => onPoke(s.uin)}>
                  补踩
                </button>
              )}
              {!blacklist.has(s.uin) && (
                <button type="button" className="rounded-full px-2 py-1 text-[11px]" style={{ background: C.sunken, color: C.muted }} onClick={() => onToggleBlacklist(s.uin, true)}>
                  拉黑
                </button>
              )}
            </div>
          ))}
          {roster.length === 0 && <div className="px-3 py-5 text-[13px]" style={{ color: C.muted }}>还没有火花名册。先跑一轮巡检。</div>}
        </div>
        <div className="pt-3 text-[11px]" style={{ color: C.faint }}>
          名册缓存于 {pet.sparkRosterAtMs > 0 ? clock(pet.sparkRosterAtMs) : '—'}；断火提醒按 gapDays ≥5 与今晚 20:00 后判断。
        </div>
      </div>
    </SheetFrame>
  );
}

function AboutSheet({
  pet,
  onClose,
  notifyGranted,
  onEnableNotify,
  onPause,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  notifyGranted: boolean;
  onEnableNotify: () => void;
  onPause: (minutes: number) => void;
}) {
  return (
    <SheetFrame title="关于" subtitle="AutoSinIn · QQ 宠物" onClose={onClose}>
      <div className="flex-1 overflow-y-auto px-5 pb-10">
        <div className="mt-4 rounded-[22px] px-4 py-4 text-[13px] leading-6" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          <div className="font-semibold">从 Autoqqpet 迁移的协议托管版</div>
          <div className="mt-1" style={{ color: C.muted }}>
            账号 {pet.uin} · {pet.petName || '未读到宠物'} · petId {pet.petId ? `${pet.petId.slice(0, 12)}…` : '—'}
          </div>
          <div className="mt-3" style={{ color: C.muted }}>
            已迁移：登录/面板/签到/信箱/道具/福袋/照顾/学工/冒险/PK/雇佣/好友/火花/日记/召回/排班/日报。
            广告与宿主 UI 不迁移。
          </div>
        </div>
        <div className="mt-3 rounded-[22px] px-4 py-4 text-[12px] leading-6" style={{ background: C.surface, border: `1px solid ${C.line}`, color: C.muted }}>
          <div>调度：{pet.scheduler.running ? '运行中' : '已停'} · 账号在线：{pet.online ? '是' : '否'}</div>
          <div>窗口：{pet.dailyWindow || pet.windowStage || '无'} · 下次唤醒：{pet.nextWakeAtMs > 0 ? clock(pet.nextWakeAtMs) : '—'}</div>
          <div>文档：docs/PET_MIGRATION.md</div>
        </div>
        <div className="mt-3 rounded-[22px] px-4 py-4 text-[12px] leading-6" style={{ background: C.surface, border: `1px solid ${C.line}`, color: C.muted }}>
          <div className="text-[13px] font-semibold" style={{ color: C.ink }}>系统通知</div>
          <div className="mt-1">开启后，新的召回/被雇/疲劳/火花提醒会弹浏览器系统通知；页面需保持打开。</div>
          <button
            type="button"
            className="aev-btn aev-btn-secondary mt-3"
            onClick={onEnableNotify}
            disabled={notifyGranted}
          >
            {notifyGranted ? '通知已开启' : '开启浏览器通知'}
          </button>
        </div>
        <div className="mt-3 rounded-[22px] px-4 py-4 text-[12px] leading-6" style={{ background: C.surface, border: `1px solid ${C.line}`, color: C.muted }}>
          <div className="text-[13px] font-semibold" style={{ color: C.ink }}>远程暂停</div>
          <div className="mt-1">
            {pet.pausedUntilMs > Date.now()
              ? `暂停到 ${clock(pet.pausedUntilMs)}（${pet.pauseReason || '手动暂停'}）`
              : '服务端无法读取 Android 息屏状态，用这里做手动暂停替代。'}
          </div>
          <div className="mt-2 flex gap-2">
            <button type="button" className="aev-btn aev-btn-secondary" onClick={() => onPause(60)}>暂停 1 小时</button>
            <button type="button" className="aev-btn aev-btn-secondary" onClick={() => onPause(0)}>恢复</button>
          </div>
        </div>
      </div>
    </SheetFrame>
  );
}

function SheetFrame({ title, subtitle, onClose, children }: { title: string; subtitle: string; onClose: () => void; children: React.ReactNode }) {
  return (
    <div className="fixed inset-0 z-50 flex justify-end" style={{ background: 'rgba(10,10,14,0.45)' }} onClick={onClose}>
      <div className="aev-sheet flex h-full w-full max-w-[460px] flex-col" style={{ background: 'var(--aev-raised)', borderRadius: '32px 0 0 32px' }} onClick={(e) => e.stopPropagation()}>
        <div className="flex items-center justify-between border-b px-5 py-4" style={{ borderColor: C.line }}>
          <div>
            <div className="text-[24px] font-bold leading-8">{title}</div>
            <div className="text-[12px]" style={{ color: C.muted }}>{subtitle}</div>
          </div>
          <button type="button" onClick={onClose} className="grid h-10 w-10 place-items-center rounded-full" style={{ background: C.sunken, color: C.muted }} aria-label="关闭">
            <X className="h-4 w-4" />
          </button>
        </div>
        {children}
      </div>
    </div>
  );
}


function ruleSentenceText(rule: PetScheduleRuleDto): string {
  const whenText =
    rule.cond === 'gold_below'
      ? `金币低于 ${rule.value} 时`
      : rule.cond === 'stamina_below'
        ? `体力低于 ${rule.value} 时`
        : rule.cond === 'clean_below'
          ? `清洁低于 ${rule.value} 时`
          : rule.cond === 'study_fee_unaffordable'
            ? '学费不够时'
            : rule.cond === 'step_unavailable'
              ? '这一步做不了时'
              : '今天学累了时';
  return `${whenText}，${ruleThenText(rule.then)}`;
}

function ruleThenText(then: string): string {
  return (
    {
      skip_step: '跳过这一步',
      pause: '停下来',
      work: '去打工',
      study: '去学习',
      adventure: '去冒险',
      care: '先照顾',
    } as Record<string, string>
  )[then] ?? then;
}

// ─── 好友备注 / 分组缓存 ─────────────────────────

function parseCsvLine(line: string): string[] {
  const out: string[] = [];
  let cur = '';
  let quoted = false;
  for (let i = 0; i < line.length; i++) {
    const c = line[i];
    if (quoted) {
      if (c === '"' && line[i + 1] === '"') {
        cur += '"';
        i++;
      } else if (c === '"') {
        quoted = false;
      } else {
        cur += c;
      }
    } else if (c === '"') {
      quoted = true;
    } else if (c === ',') {
      out.push(cur);
      cur = '';
    } else {
      cur += c;
    }
  }
  out.push(cur);
  return out.map((x) => x.trim());
}

function FriendCacheSheet({
  pet,
  onClose,
  onSaved,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  onSaved: () => void;
}) {
  const friendsQuery = useQuery({
    queryKey: ['pet-friends', pet.uin],
    queryFn: () => api.petFriends(pet.uin),
    staleTime: 60_000,
    retry: false,
  });
  const [draft, setDraft] = useState<Record<string, { remark: string; group: string; nick?: string; petId?: string }>>({});
  const [query, setQuery] = useState('');
  const [msg, setMsg] = useState('');
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    const next: Record<string, { remark: string; group: string; nick?: string; petId?: string }> = {};
    for (const f of friendsQuery.data ?? []) {
      next[f.uin] = { remark: f.remark ?? '', group: f.group ?? '', nick: f.nick, petId: f.petId };
    }
    setDraft(next);
  }, [friendsQuery.data]);

  const rows = (friendsQuery.data ?? []).filter((f) => {
    const q = query.trim().toLowerCase();
    return q === '' || f.nick.toLowerCase().includes(q) || f.uin.includes(q) || (f.remark ?? '').toLowerCase().includes(q) || (f.group ?? '').toLowerCase().includes(q);
  }).slice(0, 200);

  const save = async () => {
    setSaving(true);
    try {
      await api.petSaveFriendMeta(
        pet.uin,
        Object.entries(draft).map(([uin, v]) => {
          const f = (friendsQuery.data ?? []).find((x) => x.uin === uin);
          return { uin, nick: v.nick ?? f?.nick ?? '', petId: v.petId ?? f?.petId ?? '', remark: v.remark, group: v.group };
        }),
      );
      setMsg(`已保存 ${Object.keys(draft).length} 人的备注/分组`);
      onSaved();
    } catch (e) {
      setMsg(`保存失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setSaving(false);
    }
  };

  const exportCsv = () => {
    const header = ['uin', 'nick', 'petId', 'remark', 'group'];
    const esc = (v: string) => `"${v.replace(/"/g, '""')}"`;
    const lines = [header.join(','), ...(friendsQuery.data ?? []).map((f) => {
      const d = draft[f.uin] ?? { remark: f.remark ?? '', group: f.group ?? '' };
      return [f.uin, f.nick, f.petId, d.remark, d.group].map(esc).join(',');
    })];
    const blob = new Blob(['\ufeff' + lines.join('\n')], { type: 'text/csv;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `pet-friends-${pet.uin}.csv`;
    a.click();
    URL.revokeObjectURL(url);
  };

  const importCsv = async (file: File) => {
    const text = await file.text();
    const lines = text.replace(/^\ufeff/, '').split(/\r?\n/).filter(Boolean);
    if (lines.length === 0) return;
    const header = parseCsvLine(lines[0]).map((h) => h.toLowerCase());
    const ui = header.indexOf('uin');
    const ri = header.indexOf('remark');
    const gi = header.indexOf('group');
    const ni = header.indexOf('nick');
    const pi = header.indexOf('petid');
    if (ui < 0) {
      setMsg('CSV 缺少 uin 列');
      return;
    }
    const imported: Record<string, { remark: string; group: string; nick?: string; petId?: string }> = {};
    for (const line of lines.slice(1)) {
      const cells = parseCsvLine(line);
      const uin = cells[ui] ?? '';
      if (!/^\d+$/.test(uin)) continue;
      imported[uin] = {
        remark: ri >= 0 ? cells[ri] ?? '' : '',
        group: gi >= 0 ? cells[gi] ?? '' : '',
        nick: ni >= 0 ? cells[ni] ?? '' : '',
        petId: pi >= 0 ? cells[pi] ?? '' : '',
      };
    }
    const merged = { ...draft, ...imported };
    setDraft(merged);
    setSaving(true);
    try {
      await api.petSaveFriendMeta(
        pet.uin,
        Object.entries(merged).map(([uin, v]) => {
          const f = (friendsQuery.data ?? []).find((x) => x.uin === uin);
          return { uin, nick: v.nick ?? f?.nick ?? '', petId: v.petId ?? f?.petId ?? '', remark: v.remark, group: v.group };
        }),
      );
      setMsg(`已导入并保存 ${Object.keys(imported).length} 人`);
      onSaved();
    } catch (e) {
      setMsg(`导入失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setSaving(false);
    }
  };

  return (
    <SheetFrame title="好友备注 / 分组" subtitle={`${friendsQuery.data?.length ?? 0} 人 · 本地缓存`} onClose={onClose}>
      <div className="flex-1 overflow-y-auto px-5 pb-10">
        <div className="mt-3 flex gap-2">
          <input
            className="aev-input"
            placeholder="搜昵称 / QQ / 备注 / 分组"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
          />
        </div>
        <div className="mt-2 flex flex-wrap items-center gap-2 text-[12px]">
          <button type="button" className="aev-btn aev-btn-secondary" onClick={save} disabled={saving}>
            {saving ? '保存中…' : '保存备注/分组'}
          </button>
          <button type="button" className="text-[12px]" style={{ color: C.accent }} onClick={exportCsv}>
            导出 CSV
          </button>
          <label className="cursor-pointer text-[12px]" style={{ color: C.accent }}>
            导入 CSV
            <input
              type="file"
              accept=".csv,text/csv"
              className="hidden"
              onChange={(e) => {
                const f = e.target.files?.[0];
                if (f) void importCsv(f);
                e.target.value = '';
              }}
            />
          </label>
        </div>
        {msg && <div className="mt-1 text-[12px]" style={{ color: C.muted }}>{msg}</div>}

        <div className="mt-3 rounded-[22px] py-1" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          {rows.map((f) => {
            const d = draft[f.uin] ?? { remark: '', group: '' };
            return (
              <div key={f.uin} className="border-b px-3 py-2 last:border-b-0" style={{ borderColor: C.line }}>
                <div className="flex items-center gap-2">
                  <span className="min-w-0 flex-1 truncate text-[13px] font-medium">{f.nick || f.uin}</span>
                  <span className="aev-tnum text-[11px]" style={{ color: C.muted }}>{f.uin}</span>
                </div>
                <div className="mt-1 flex gap-2">
                  <input
                    className="aev-input !py-1 text-[12px]"
                    placeholder="备注"
                    value={d.remark}
                    onChange={(e) => setDraft((prev) => ({ ...prev, [f.uin]: { ...d, remark: e.target.value } }))}
                  />
                  <input
                    className="aev-input !py-1 text-[12px]"
                    placeholder="分组"
                    value={d.group}
                    onChange={(e) => setDraft((prev) => ({ ...prev, [f.uin]: { ...d, group: e.target.value } }))}
                  />
                </div>
              </div>
            );
          })}
          {rows.length === 0 && (
            <div className="px-3 py-5 text-[13px]" style={{ color: C.muted }}>
              没有匹配的好友；先在火花页刷新好友池。
            </div>
          )}
        </div>
      </div>
    </SheetFrame>
  );
}
