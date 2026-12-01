import { useState } from 'react';
import { ArrowDown, ArrowUp, CalendarRange, Copy, GripVertical, Plus, Trash2 } from 'lucide-react';
import { PetCatalogSnapshotDto, PetScheduleDto, PetScheduleRuleDto, PetScheduleStepDto } from '../../api';
import {
  C,
  SCHEDULE_TEMPLATES,
  durationText,
  kindLabel,
  ruleSentenceText,
  scheduleGoalText,
  scheduleGroupText,
  scheduleItemText,
} from './petUtils';
import { Group, PetSheet } from './PetPrimitives';

export function ScheduleEditor({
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
      const n =
        goal === 'forever'
          ? 0
          : goal === 'minutes'
            ? clampInt(s.n, 5, 720, 30)
            : clampInt(s.n, 1, 99, 1);
      const attr = ['', '力量', '智力', '魅力', '随机'].includes(s.attr ?? '') ? (s.attr ?? '') : '';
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
            {SCHEDULE_TEMPLATES.map((tpl) => (
              <button
                key={tpl.name}
                type="button"
                onClick={() => onChange({ ...schedule, enabled: true, steps: normalizeSteps(tpl.steps), rules })}
                className="rounded-[16px] px-3 py-2 text-left"
                style={{ background: C.sunken, border: `1px solid ${C.line}` }}
              >
                <span className="block text-[13px] font-medium">{tpl.name}</span>
                <span className="mt-0.5 block text-[12px]" style={{ color: C.muted }}>
                  {tpl.steps
                    .map(
                      (s) =>
                        `${s.kind === 'study' ? '学习' : s.kind === 'work' ? '打工' : '冒险'}${s.goal === 'forever' ? '无限' : `${s.n}${s.goal === 'minutes' ? '分' : '次'}`}`,
                    )
                    .join(' → ')}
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
            <label className="flex shrink-0 items-center gap-1 text-[12px]" style={{ color: C.muted }}>
              <input
                type="checkbox"
                checked={st.enabled}
                onChange={(e) => updateStep(idx, { enabled: e.target.checked })}
              />
              启用
            </label>
          </div>
          <div className="mt-2 flex items-center gap-1 border-t pt-2 text-[12px]" style={{ borderColor: C.line, color: C.muted }}>
            <button type="button" className="rounded px-2 py-1" style={{ background: C.sunken }} onClick={() => moveStep(idx, -1)} disabled={idx === 0}>
              <ArrowUp className="mr-0.5 inline h-3 w-3" />
              上移
            </button>
            <button type="button" className="rounded px-2 py-1" style={{ background: C.sunken }} onClick={() => moveStep(idx, 1)} disabled={idx === steps.length - 1}>
              <ArrowDown className="mr-0.5 inline h-3 w-3" />
              下移
            </button>
            <button type="button" className="rounded px-2 py-1" style={{ background: C.sunken }} onClick={() => duplicateStep(idx)}>
              <Copy className="mr-0.5 inline h-3 w-3" />
              复制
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
              <Trash2 className="mr-0.5 inline h-3 w-3" />
              删除
            </button>
          </div>
        </div>
      ))}

      <div className="mt-3 flex items-center justify-between border-t pt-3" style={{ borderColor: C.line }}>
        <div>
          <div className="text-[13px] font-medium">例外规则</div>
          <div className="text-[12px]" style={{ color: C.muted }}>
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
          className="flex w-full items-center gap-2 border-b py-2.5 text-left text-[12px] last:border-b-0"
          style={{ borderColor: C.line }}
        >
          <span className="min-w-0 flex-1">{ruleSentenceText(r)}</span>
          <span className="shrink-0" style={{ color: C.accent }}>
            编辑
          </span>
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
      ? (catalog?.jobs ?? [])
      : step.kind === 'study'
        ? (catalog?.courses ?? [])
        : (catalog?.adventures ?? []);
  const items = catalogItems.filter((it) => {
    if (step.kind === 'work' && step.career > 0 && it.career !== step.career) return false;
    if (step.kind === 'study' && step.attr && it.attr !== step.attr) return false;
    return true;
  });
  const [refreshing, setRefreshing] = useState(false);

  return (
    <PetSheet
      variant="modal"
      zIndexClass="z-[60]"
      title={`第 ${index + 1} 步`}
      subtitle="做什么，做到什么程度"
      onClose={onClose}
    >
      <div className="aev-scroll flex-1 overflow-y-auto px-5 py-4">
        <label className="block text-[12px]" style={{ color: C.muted }}>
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

        {step.kind === 'work' && (() => {
          const allJobs = catalog?.jobs ?? [];
          const careerMap = new Map<number, { id: number; label: string }>();
          for (const c of catalog?.careers ?? []) {
            if (c.career > 0 && !careerMap.has(c.career)) {
              careerMap.set(c.career, { id: c.career, label: c.name?.trim() || `职业 ${c.career}` });
            }
          }
          for (const j of allJobs) {
            if (j.career <= 0) continue;
            if (!careerMap.has(j.career)) {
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
          }
          const careerOptions = Array.from(careerMap.values());
          const hasCurrent = step.career > 0 && careerMap.has(step.career);
          return (
            <label className="mt-3 block text-[12px]" style={{ color: C.muted }}>
              去哪打工
              <select
                className="aev-input mt-1"
                value={step.career}
                onChange={(e) => {
                  const nextCareer = Number(e.target.value);
                  const found = careerMap.get(nextCareer);
                  onChange({
                    career: nextCareer,
                    groupName: found?.label ?? '',
                    itemName: '',
                    sub: 0,
                    dur: 0,
                  });
                }}
              >
                <option value={0}>任意职业（自动选最划算）</option>
                {!hasCurrent && step.career > 0 && (
                  <option value={step.career}>
                    {step.groupName || `职业 ${step.career}`}
                  </option>
                )}
                {careerOptions.map((c) => (
                  <option key={c.id} value={c.id}>
                    {c.label}
                  </option>
                ))}
              </select>
              {careerOptions.length === 0 && (
                <span className="mt-1 block text-[12px]">
                  尚未读到职业目录，点下方「刷新目录」后会列出全部已解锁职业。
                </span>
              )}
            </label>
          );
        })()}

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
                    try {
                      await onRefreshCatalog();
                    } finally {
                      setRefreshing(false);
                    }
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
                  ...(step.kind === 'work' ? { career: item.career, groupName: item.careerName || step.groupName } : {}),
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
                  {!it.canDo ? ' · 当前暂不可做' : ''}
                </option>
              ))}
            </select>
          )}
          {onRefreshCatalog && (
            <button
              type="button"
              className="mt-1 text-[12px]"
              style={{ color: C.accent }}
              disabled={refreshing}
              onClick={async () => {
                setRefreshing(true);
                try {
                  await onRefreshCatalog();
                } finally {
                  setRefreshing(false);
                }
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
    </PetSheet>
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
    <PetSheet
      variant="modal"
      zIndexClass="z-[60]"
      title="例外规则"
      subtitle="什么时候，怎么办"
      onClose={onClose}
    >
      <div className="aev-scroll flex-1 overflow-y-auto px-5 py-4">
        <label className="block text-[12px]" style={{ color: C.muted }}>
          什么时候
          <select
            className="aev-input mt-1"
            value={rule.cond}
            onChange={(e) => {
              const cond = e.target.value;
              onChange({
                cond,
                value: cond === 'gold_below' ? 500 : ['stamina_below', 'clean_below'].includes(cond) ? 30 : 0,
              });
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
    </PetSheet>
  );
}
