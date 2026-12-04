import { useMemo, useState } from 'react';
import { Plus } from 'lucide-react';
import type {
  PetCatalogSnapshotDto,
  PetScheduleDto,
  PetScheduleRuleDto,
  PetScheduleStepDto,
} from '../../api';
import { C, SCHEDULE_TEMPLATES } from './petUtils';
import { ScheduleRulesSection } from './ScheduleRulesSection';
import { ScheduleStepCard } from './ScheduleStepCard';
import {
  buildScheduleCareerOptions,
  normalizeScheduleRules,
  normalizeScheduleSteps,
  type ScheduleLiveProgress,
} from './scheduleUtils';

export { normalizeScheduleRules, normalizeScheduleSteps, type ScheduleLiveProgress };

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

  const careerOptions = useMemo(() => buildScheduleCareerOptions(catalog), [catalog]);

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
      if (cur === null || cur === idx) return null;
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
          style={{
            background: `color-mix(in srgb, ${C.warning} 12%, transparent)`,
            color: C.warning,
          }}
        >
          {notice}
        </div>
      )}

      {/* 步骤区 */}
      <section>
        <div className="flex items-center justify-between pb-2">
          <div className="ui-section-label px-1">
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
          <div
            className="rounded-[16px] px-4 py-4"
            style={{ background: C.surface, border: `1px solid ${C.line}` }}
          >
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
                  <div className="mt-0.5 text-[12px]" style={{ color: C.muted }}>
                    {tpl.blurb}
                  </div>
                </button>
              ))}
            </div>
          </div>
        ) : (
          <div className="space-y-2">
            {steps.map((step, idx) => (
              <ScheduleStepCard
                key={step.id || idx}
                step={step}
                idx={idx}
                isLast={idx === steps.length - 1}
                isExpanded={expandedStep === idx}
                isDragging={dragIndex === idx}
                catalog={catalog}
                careerOptions={careerOptions}
                liveProgress={liveProgress}
                onToggleExpand={() => setExpandedStep(expandedStep === idx ? null : idx)}
                onUpdate={(patch) => updateStep(idx, patch)}
                onMove={(delta) => moveStep(idx, delta)}
                onDuplicate={() => duplicateStep(idx)}
                onRemove={() => removeStep(idx)}
                onDragStart={() => setDragIndex(idx)}
                onDrop={() => {
                  if (dragIndex !== null) reorderStep(dragIndex, idx);
                  setDragIndex(null);
                }}
                onDragEnd={() => setDragIndex(null)}
              />
            ))}
          </div>
        )}
      </section>

      <ScheduleRulesSection
        rules={rules}
        onAddRule={addRule}
        onUpdateRule={updateRule}
        onMoveRule={moveRule}
        onRemoveRule={(idx) => setRules(rules.filter((_, i) => i !== idx))}
      />
    </div>
  );
}
