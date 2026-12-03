import { useMemo, useState } from 'react';
import {
  ArrowDown,
  ArrowUp,
  ChevronDown,
  ChevronUp,
  Copy,
  GripVertical,
  Plus,
  Trash2,
} from 'lucide-react';
import {
  PetCatalogSnapshotDto,
  PetScheduleDto,
  PetScheduleRuleDto,
  PetScheduleStepDto,
} from '../../api';
import { SegmentedControl } from '../ui/SegmentedControl';
import { Switch } from '../ui/Switch';
import {
  C,
  SCHEDULE_TEMPLATES,
  durationText,
  kindLabel,
  kindTint,
  scheduleGoalText,
  scheduleGroupText,
  scheduleItemText,
} from './petUtils';

export interface ScheduleLiveProgress {
  enabled: boolean;
  cursor: number;
  finished: boolean;
  stepCount: Record<string, number>;
  stepMinutes: Record<string, number>;
}

const VALID_KINDS = ['study', 'work', 'adventure'] as const;
const VALID_GOALS = ['count', 'minutes', 'forever'] as const;
const VALID_ATTRS = ['', '力量', '智力', '魅力', '随机'] as const;
const VALID_CONDS = [
  'gold_below',
  'stamina_below',
  'clean_below',
  'study_fee_unaffordable',
  'step_unavailable',
  'pay_tired',
] as const;
const VALID_THENS = ['pause', 'work', 'study', 'adventure', 'care', 'skip_step'] as const;

const COUNT_PRESETS = [1, 2, 3, 5, 10] as const;
const MINUTE_PRESETS = [30, 60, 120, 180] as const;

function clampInt(v: number, min: number, max: number, fallback: number): number {
  const n = Number.isFinite(v) ? Math.round(v) : fallback;
  return Math.max(min, Math.min(max, n));
}

export function normalizeScheduleSteps(
  raw: PetScheduleStepDto[],
  onDowngradeForever?: () => void,
): PetScheduleStepDto[] {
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
    const kind = (VALID_KINDS as readonly string[]).includes(s.kind) ? s.kind : 'study';
    let goal = (VALID_GOALS as readonly string[]).includes(s.goal) ? s.goal : 'count';
    if (goal === 'forever' && i !== raw.length - 1) {
      goal = 'count';
      foreverDowngraded = true;
    }
    const n =
      goal === 'forever'
        ? 0
        : goal === 'minutes'
          ? clampInt(s.n, 5, 720, 30)
          : clampInt(s.n, 1, 99, 1);
    const attr = (VALID_ATTRS as readonly string[]).includes(s.attr ?? '') ? (s.attr ?? '') : '';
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
  if (foreverDowngraded && onDowngradeForever) onDowngradeForever();
  return out;
}

export function normalizeScheduleRules(raw: PetScheduleRuleDto[]): PetScheduleRuleDto[] {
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
      cond: (VALID_CONDS as readonly string[]).includes(r.cond) ? r.cond : 'step_unavailable',
      value: clampInt(r.value ?? 0, 0, 1_000_000, 0),
      then: (VALID_THENS as readonly string[]).includes(r.then) ? r.then : 'skip_step',
    };
  });
}

export function ScheduleEditor({
  schedule,
  onChange,
  catalog,
  liveProgress,
  initialExpandedStep = null,
}: {
  schedule: PetScheduleDto;
  onChange: (next: PetScheduleDto) => void;
  catalog?: PetCatalogSnapshotDto;
  onRefreshCatalog?: () => Promise<void>;
  liveProgress?: ScheduleLiveProgress;
  initialExpandedStep?: number | null;
}) {
  const steps = schedule.steps ?? [];
  const rules = schedule.rules ?? [];
  const [notice, setNotice] = useState('');
  const [expandedStep, setExpandedStep] = useState<number | null>(initialExpandedStep);
  const [dragIndex, setDragIndex] = useState<number | null>(null);

  const careerOptions = useMemo(() => {
    const allJobs = catalog?.jobs ?? [];
    const careerMap = new Map<number, { id: number; label: string }>();
    for (const c of catalog?.careers ?? []) {
      if (c.career > 0 && !careerMap.has(c.career)) {
        careerMap.set(c.career, { id: c.career, label: c.name?.trim() || `职业 ${c.career}` });
      }
    }
    for (const j of allJobs) {
      if (j.career <= 0 || careerMap.has(j.career)) continue;
      const sampleNames = allJobs
        .filter((x) => x.career === j.career)
        .map((x) => x.name)
        .slice(0, 2)
        .join(' / ');
      const label = j.careerName?.trim()
        ? j.careerName.trim()
        : sampleNames
          ? `职业 ${j.career}（${sampleNames}）`
          : `职业 ${j.career}`;
      careerMap.set(j.career, { id: j.career, label });
    }
    return { map: careerMap, list: Array.from(careerMap.values()) };
  }, [catalog?.careers, catalog?.jobs]);

  const setSteps = (next: PetScheduleStepDto[]) =>
    onChange({
      ...schedule,
      steps: normalizeScheduleSteps(next, () =>
        setNotice('只有最后一步允许「一直循环」，已自动把前面的步骤改为按次数。'),
      ),
    });

  const setRules = (next: PetScheduleRuleDto[]) =>
    onChange({ ...schedule, rules: normalizeScheduleRules(next) });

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
    setExpandedStep((cur) => (cur === idx ? target : cur === target ? idx : cur));
  };

  const reorderStep = (from: number, to: number) => {
    if (from === to || from < 0 || to < 0 || from >= steps.length || to >= steps.length) return;
    const next = [...steps];
    const [moved] = next.splice(from, 1);
    next.splice(to, 0, moved);
    setSteps(next);
    setExpandedStep((cur) => (cur === from ? to : cur));
  };

  const duplicateStep = (idx: number) => {
    const src = steps[idx];
    const copy: PetScheduleStepDto = { ...src, id: `s${Date.now().toString(36)}${steps.length}` };
    const next = [...steps];
    next.splice(idx + 1, 0, copy);
    setSteps(next);
    setExpandedStep(idx + 1);
  };

  const removeStep = (idx: number) => {
    setSteps(steps.filter((_, i) => i !== idx));
    setExpandedStep((cur) => {
      if (cur === null) return null;
      if (cur === idx) return null;
      return cur > idx ? cur - 1 : cur;
    });
  };

  const addStep = () => {
    const id = `s${Date.now().toString(36)}${steps.length}`;
    const nextIdx = steps.length;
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
    setExpandedStep(nextIdx);
  };

  const addRule = () => {
    if (rules.length >= 20) {
      setNotice('例外规则最多 20 条。');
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
  };

  const updateRule = (idx: number, patch: Partial<PetScheduleRuleDto>) => {
    const next = [...rules];
    next[idx] = { ...next[idx], ...patch };
    setRules(next);
  };

  const moveRule = (idx: number, delta: -1 | 1) => {
    const target = idx + delta;
    if (target < 0 || target >= rules.length) return;
    const next = [...rules];
    const [item] = next.splice(idx, 1);
    next.splice(target, 0, item);
    setRules(next);
  };

  return (
    <div className="space-y-5">
      {notice && (
        <div
          className="rounded-xl px-3 py-2 text-[12px]"
          style={{ background: `color-mix(in srgb, ${C.warning} 12%, transparent)`, color: C.warning }}
        >
          {notice}
        </div>
      )}

      {/* 步骤区 */}
      <section>
        <div className="flex items-center justify-between pb-2">
          <div className="aev-section-label px-1">
            {steps.length === 0 ? '步骤' : `步骤 · ${steps.length}`}
            <span className="ml-2 font-normal" style={{ color: C.muted }}>
              点击卡片展开修改，拖动排序
            </span>
          </div>
          <button
            type="button"
            className="inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[12px] font-medium transition-opacity hover:opacity-85"
            style={{ background: `color-mix(in srgb, ${C.accent} 12%, transparent)`, color: C.accent }}
            onClick={addStep}
          >
            <Plus className="h-3.5 w-3.5" />
            添加步骤
          </button>
        </div>

        {steps.length === 0 ? (
          <div className="rounded-[16px] px-4 py-4" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            <div className="text-[14px] font-semibold">还没有排班步骤</div>
            <div className="mt-0.5 text-[12px]" style={{ color: C.muted }}>
              选一个模板快速开始，或点右上角「添加步骤」自由编排。
            </div>
            <div className="mt-3 grid grid-cols-1 gap-2 sm:grid-cols-3">
              {SCHEDULE_TEMPLATES.map((tpl) => (
                <button
                  key={tpl.name}
                  type="button"
                  onClick={() => {
                    onChange({
                      ...schedule,
                      enabled: true,
                      steps: normalizeScheduleSteps(tpl.steps),
                      rules,
                    });
                    setExpandedStep(0);
                  }}
                  className="rounded-[12px] px-3 py-2.5 text-left transition-colors hover:opacity-90"
                  style={{ background: C.sunken, border: `1px solid ${C.line}` }}
                >
                  <div className="text-[13px] font-medium">{tpl.name}</div>
                  <div className="mt-0.5 text-[11.5px]" style={{ color: C.muted }}>
                    {tpl.blurb}
                  </div>
                </button>
              ))}
            </div>
          </div>
        ) : (
          <div className="space-y-2">
            {steps.map((step, idx) => {
              const isExpanded = expandedStep === idx;
              const isLast = idx === steps.length - 1;
              const tint = kindTint(step.kind);
              const count = liveProgress?.stepCount[step.id] ?? 0;
              const mins = liveProgress?.stepMinutes[step.id] ?? 0;
              const active =
                Boolean(liveProgress?.enabled) &&
                idx === liveProgress?.cursor &&
                !liveProgress?.finished;
              const done = step.goal === 'minutes' ? mins : count;

              const catalogItems =
                step.kind === 'work'
                  ? (catalog?.jobs ?? [])
                  : step.kind === 'study'
                    ? (catalog?.courses ?? [])
                    : (catalog?.adventures ?? []);
              const filteredItems = catalogItems.filter((it) => {
                if (step.kind === 'work' && step.career > 0 && it.career !== step.career) return false;
                if (step.kind === 'study' && step.attr && it.attr !== step.attr) return false;
                return true;
              });

              const goalOptions = isLast
                ? ([
                    { value: 'count', label: '按次数' },
                    { value: 'minutes', label: '按时长' },
                    { value: 'forever', label: '一直循环' },
                  ] as const)
                : ([
                    { value: 'count', label: '按次数' },
                    { value: 'minutes', label: '按时长' },
                  ] as const);

              const hasCurrentCareer = step.career > 0 && careerOptions.map.has(step.career);

              return (
                <div
                  key={step.id || idx}
                  className="rounded-[16px] transition-colors"
                  style={{
                    background: C.surface,
                    border: `1px solid ${isExpanded ? C.accent : active ? tint : C.line}`,
                    opacity: dragIndex === idx ? 0.55 : step.enabled ? 1 : 0.58,
                  }}
                  draggable={!isExpanded}
                  onDragStart={() => setDragIndex(idx)}
                  onDragOver={(e) => e.preventDefault()}
                  onDrop={(e) => {
                    e.preventDefault();
                    if (dragIndex !== null) reorderStep(dragIndex, idx);
                    setDragIndex(null);
                  }}
                  onDragEnd={() => setDragIndex(null)}
                >
                  {/* 折叠态头部：进度 + 摘要 + 启用开关 */}
                  <div className="flex items-center gap-2 px-3 py-3">
                    <span
                      className="cursor-grab text-[var(--label-tertiary)]"
                      style={{ color: C.faint }}
                      title="拖动排序"
                    >
                      <GripVertical className="h-4 w-4" />
                    </span>

                    <button
                      type="button"
                      className="min-w-0 flex-1 text-left"
                      onClick={() => setExpandedStep(isExpanded ? null : idx)}
                    >
                      <div className="flex items-center gap-1.5">
                        <span
                          className="aev-tnum inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-full text-[11px] font-semibold"
                          style={{
                            background: `color-mix(in srgb, ${tint} 15%, transparent)`,
                            color: tint,
                          }}
                        >
                          {idx + 1}
                        </span>
                        <span className="truncate text-[13px] font-medium">
                          {kindLabel(step.kind)} · {scheduleGroupText(step)}
                        </span>
                        {active && (
                          <span
                            className="aev-pill shrink-0 !py-0.5 text-[11px]"
                            style={{
                              background: `color-mix(in srgb, ${tint} 14%, transparent)`,
                              color: tint,
                            }}
                          >
                            进行中
                          </span>
                        )}
                      </div>
                      <div className="mt-0.5 flex flex-wrap items-center gap-x-2 pl-6 text-[12px]" style={{ color: C.muted }}>
                        <span className="truncate">
                          {scheduleItemText(step)} · {scheduleGoalText(step)}
                        </span>
                        {liveProgress && (
                          <span className="aev-tnum shrink-0" style={{ color: active ? tint : C.faint }}>
                            {step.goal === 'forever'
                              ? `已 ${count} 次`
                              : step.goal === 'minutes'
                                ? `${mins}/${step.n} 分钟`
                                : `${count}/${step.n} 次`}
                          </span>
                        )}
                      </div>
                    </button>

                    <div className="flex shrink-0 items-center gap-2">
                      <Switch
                        checked={step.enabled}
                        ariaLabel={`启用第 ${idx + 1} 步`}
                        onChange={(checked) => updateStep(idx, { enabled: checked })}
                      />
                      <button
                        type="button"
                        aria-label={isExpanded ? '收起步骤' : '展开编辑步骤'}
                        className="rounded-lg p-1 transition-colors"
                        style={{ color: C.muted }}
                        onClick={() => setExpandedStep(isExpanded ? null : idx)}
                      >
                        {isExpanded ? <ChevronUp className="h-4 w-4" /> : <ChevronDown className="h-4 w-4" />}
                      </button>
                    </div>
                  </div>

                  {/* 细进度条（仅未展开且有进度时显示） */}
                  {!isExpanded && liveProgress && step.goal !== 'forever' && step.n > 0 && (done > 0 || active) && (
                    <div className="px-3 pb-2.5">
                      <div className="h-1 w-full overflow-hidden rounded-full" style={{ background: C.sunken }}>
                        <div
                          className="h-full rounded-full transition-all"
                          style={{
                            width: `${Math.max(0, Math.min(100, (done / step.n) * 100))}%`,
                            background: active ? tint : C.muted,
                          }}
                        />
                      </div>
                    </div>
                  )}

                  {/* 行内展开编辑面板 */}
                  {isExpanded && (
                    <div
                      className="space-y-3 border-t px-3.5 pb-3.5 pt-3"
                      style={{ borderColor: C.line }}
                    >
                      <div>
                        <div className="mb-1.5 text-[11.5px] font-medium" style={{ color: C.muted }}>
                          做什么
                        </div>
                        <SegmentedControl
                          fullWidth
                          value={
                            (step.kind === 'study' || step.kind === 'adventure' ? step.kind : 'work') as
                              | 'work'
                              | 'study'
                              | 'adventure'
                          }
                          onChange={(kind) =>
                            updateStep(idx, {
                              kind,
                              sub: 0,
                              career: 0,
                              attr: '',
                              groupName: '',
                              itemName: '',
                            })
                          }
                          options={[
                            { value: 'work', label: '打工' },
                            { value: 'study', label: '学习' },
                            { value: 'adventure', label: '冒险' },
                          ]}
                        />
                      </div>

                      <div className={`grid gap-2.5 ${step.kind === 'adventure' ? 'grid-cols-1' : 'grid-cols-1 sm:grid-cols-2'}`}>
                        {step.kind === 'work' && (
                          <label className="block text-[11.5px]" style={{ color: C.muted }}>
                            去哪打工
                            <select
                              className="aev-input mt-1"
                              value={step.career}
                              onChange={(e) => {
                                const nextCareer = Number(e.target.value);
                                const found = careerOptions.map.get(nextCareer);
                                updateStep(idx, {
                                  career: nextCareer,
                                  groupName: found?.label ?? '',
                                  itemName: '',
                                  sub: 0,
                                  dur: 0,
                                });
                              }}
                            >
                              <option value={0}>任意职业（自动选最划算）</option>
                              {!hasCurrentCareer && step.career > 0 && (
                                <option value={step.career}>
                                  {step.groupName || `职业 ${step.career}`}
                                </option>
                              )}
                              {careerOptions.list.map((c) => (
                                <option key={c.id} value={c.id}>
                                  {c.label}
                                </option>
                              ))}
                            </select>
                          </label>
                        )}

                        {step.kind === 'study' && (
                          <label className="block text-[11.5px]" style={{ color: C.muted }}>
                            加哪个属性
                            <select
                              className="aev-input mt-1"
                              value={step.attr}
                              onChange={(e) => updateStep(idx, { attr: e.target.value, itemName: '', sub: 0, dur: 0 })}
                            >
                              <option value="">任意属性</option>
                              <option value="力量">力量</option>
                              <option value="智力">智力</option>
                              <option value="魅力">魅力</option>
                              <option value="随机">随机</option>
                            </select>
                          </label>
                        )}

                        <label className="block text-[11.5px]" style={{ color: C.muted }}>
                          做哪一条
                          {filteredItems.length === 0 ? (
                            <div className="mt-1 rounded-xl px-3 py-2 text-[12px]" style={{ background: C.sunken }}>
                              暂无目录，按「自动选最划算的」执行（可点顶部刷新目录）。
                            </div>
                          ) : (
                            <select
                              className="aev-input mt-1"
                              value={filteredItems.some((it) => it.name === step.itemName) ? step.itemName : ''}
                              onChange={(e) => {
                                const name = e.target.value;
                                const item = filteredItems.find((it) => it.name === name);
                                if (!item) {
                                  updateStep(idx, { itemName: '', sub: 0, dur: 0 });
                                  return;
                                }
                                updateStep(idx, {
                                  itemName: item.name,
                                  sub: item.sub,
                                  dur: item.durationMin,
                                  ...(step.kind === 'work'
                                    ? { career: item.career, groupName: item.careerName || step.groupName }
                                    : {}),
                                  ...(step.kind === 'study' ? { attr: item.attr } : {}),
                                });
                              }}
                            >
                              <option value="">自动选最划算的</option>
                              {filteredItems.map((it) => (
                                <option key={`${it.name}-${it.sub}`} value={it.name}>
                                  {it.name} · {durationText(it.durationMin)}
                                  {step.kind === 'study' && it.attr ? ` · +${it.attr}` : ''}
                                  {step.kind === 'study' && it.fee > 0 ? ` · 学费 ${it.fee}` : ''}
                                  {!it.canDo ? ' · 暂不可做' : ''}
                                </option>
                              ))}
                            </select>
                          )}
                        </label>
                      </div>

                      <div className="space-y-2">
                        <div className="text-[11.5px] font-medium" style={{ color: C.muted }}>
                          做到什么程度
                        </div>
                        <SegmentedControl
                          fullWidth
                          value={
                            (step.goal === 'minutes' || (step.goal === 'forever' && isLast)
                              ? step.goal
                              : 'count') as 'count' | 'minutes' | 'forever'
                          }
                          onChange={(goal) =>
                            updateStep(idx, {
                              goal,
                              n: goal === 'forever' ? 0 : goal === 'minutes' ? 60 : 1,
                            })
                          }
                          options={goalOptions}
                        />

                        {step.goal !== 'forever' && (
                          <div className="flex flex-wrap items-center gap-1.5 pt-0.5">
                            {(step.goal === 'minutes' ? MINUTE_PRESETS : COUNT_PRESETS).map((preset) => {
                              const selected = step.n === preset;
                              return (
                                <button
                                  key={preset}
                                  type="button"
                                  onClick={() => updateStep(idx, { n: preset })}
                                  className="aev-tnum rounded-full px-2.5 py-1 text-[12px] font-medium transition-colors"
                                  style={{
                                    background: selected
                                      ? `color-mix(in srgb, ${C.accent} 16%, transparent)`
                                      : C.sunken,
                                    color: selected ? C.accent : C.muted,
                                  }}
                                >
                                  {preset}
                                  {step.goal === 'minutes' ? ' 分' : ' 次'}
                                </button>
                              );
                            })}
                            <div className="ml-auto flex items-center gap-1.5">
                              <input
                                type="number"
                                className="aev-input aev-tnum !w-[76px] !py-1 text-center"
                                min={step.goal === 'minutes' ? 5 : 1}
                                max={step.goal === 'minutes' ? 720 : 99}
                                value={step.n}
                                onChange={(e) => updateStep(idx, { n: Number(e.target.value) })}
                              />
                              <span className="text-[12px]" style={{ color: C.muted }}>
                                {step.goal === 'minutes' ? '分钟' : '次'}
                              </span>
                            </div>
                          </div>
                        )}
                      </div>

                      <div
                        className="flex flex-wrap items-center gap-1.5 border-t pt-2.5 text-[12px]"
                        style={{ borderColor: C.line, color: C.muted }}
                      >
                        <button
                          type="button"
                          className="rounded-lg px-2 py-1 disabled:opacity-40"
                          style={{ background: C.sunken }}
                          onClick={() => moveStep(idx, -1)}
                          disabled={idx === 0}
                        >
                          <ArrowUp className="mr-0.5 inline h-3 w-3" />
                          上移
                        </button>
                        <button
                          type="button"
                          className="rounded-lg px-2 py-1 disabled:opacity-40"
                          style={{ background: C.sunken }}
                          onClick={() => moveStep(idx, 1)}
                          disabled={isLast}
                        >
                          <ArrowDown className="mr-0.5 inline h-3 w-3" />
                          下移
                        </button>
                        <button
                          type="button"
                          className="rounded-lg px-2 py-1"
                          style={{ background: C.sunken }}
                          onClick={() => duplicateStep(idx)}
                        >
                          <Copy className="mr-0.5 inline h-3 w-3" />
                          复制
                        </button>
                        <button
                          type="button"
                          className="ml-auto rounded-lg px-2 py-1"
                          style={{
                            background: `color-mix(in srgb, ${C.danger} 12%, transparent)`,
                            color: C.danger,
                          }}
                          onClick={() => removeStep(idx)}
                        >
                          <Trash2 className="mr-0.5 inline h-3 w-3" />
                          删除
                        </button>
                      </div>
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        )}
      </section>

      {/* 例外规则区（行内一句话编辑，无二级弹窗） */}
      <section>
        <div className="flex items-center justify-between pb-2">
          <div className="aev-section-label px-1">
            例外规则{rules.length > 0 ? ` · ${rules.length}/20` : ''}
          </div>
          <button
            type="button"
            disabled={rules.length >= 20}
            className="inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[12px] font-medium disabled:opacity-40"
            style={{ background: `color-mix(in srgb, ${C.accent} 12%, transparent)`, color: C.accent }}
            onClick={addRule}
          >
            <Plus className="h-3.5 w-3.5" />
            添加规则
          </button>
        </div>

        <div className="rounded-[16px] px-3.5 py-2" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          {rules.length === 0 ? (
            <div className="py-2 text-[12px]" style={{ color: C.muted }}>
              未配置规则时，当前步骤做不了会默认跳到下一步。
            </div>
          ) : (
            <div className="divide-y" style={{ borderColor: C.line }}>
              {rules.map((r, idx) => {
                const numeric = ['gold_below', 'stamina_below', 'clean_below'].includes(r.cond);
                return (
                  <div key={r.id || idx} className="flex flex-wrap items-center gap-1.5 py-2.5 text-[12px]">
                    <span style={{ color: C.muted }}>当</span>
                    <select
                      className="aev-input !w-auto !py-1 text-[12px]"
                      value={r.cond}
                      onChange={(e) => {
                        const cond = e.target.value;
                        updateRule(idx, {
                          cond,
                          value:
                            cond === 'gold_below'
                              ? 500
                              : ['stamina_below', 'clean_below'].includes(cond)
                                ? 30
                                : 0,
                        });
                      }}
                    >
                      <option value="gold_below">金币低于</option>
                      <option value="stamina_below">体力低于</option>
                      <option value="clean_below">清洁低于</option>
                      <option value="study_fee_unaffordable">学费不够</option>
                      <option value="step_unavailable">这步做不了</option>
                      <option value="pay_tired">今日已判疲劳</option>
                    </select>

                    {numeric && (
                      <input
                        type="number"
                        className="aev-input aev-tnum !w-[74px] !py-1 text-center text-[12px]"
                        min={0}
                        max={r.cond === 'gold_below' ? 100000 : 100}
                        value={r.value}
                        onChange={(e) => updateRule(idx, { value: Number(e.target.value) })}
                      />
                    )}

                    <span style={{ color: C.muted }}>→</span>

                    <select
                      className="aev-input !w-auto !py-1 text-[12px]"
                      value={r.then}
                      onChange={(e) => updateRule(idx, { then: e.target.value })}
                    >
                      <option value="skip_step">跳过这步</option>
                      <option value="pause">停下来</option>
                      <option value="work">去打工</option>
                      <option value="study">去学习</option>
                      <option value="adventure">去冒险</option>
                      <option value="care">先照顾</option>
                    </select>

                    <div className="ml-auto flex items-center gap-1">
                      <button
                        type="button"
                        aria-label="规则上移"
                        disabled={idx === 0}
                        className="rounded p-1 disabled:opacity-30"
                        style={{ color: C.muted }}
                        onClick={() => moveRule(idx, -1)}
                      >
                        <ArrowUp className="h-3.5 w-3.5" />
                      </button>
                      <button
                        type="button"
                        aria-label="规则下移"
                        disabled={idx === rules.length - 1}
                        className="rounded p-1 disabled:opacity-30"
                        style={{ color: C.muted }}
                        onClick={() => moveRule(idx, 1)}
                      >
                        <ArrowDown className="h-3.5 w-3.5" />
                      </button>
                      <button
                        type="button"
                        aria-label="删除规则"
                        className="rounded p-1"
                        style={{ color: C.danger }}
                        onClick={() => setRules(rules.filter((_, i) => i !== idx))}
                      >
                        <Trash2 className="h-3.5 w-3.5" />
                      </button>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>
        <div className="mt-1.5 px-1 text-[11.5px]" style={{ color: C.muted }}>
          规则从上往下匹配，第一条命中的生效。喂食洗澡永远优先，不用写进排班。
        </div>
      </section>
    </div>
  );
}
