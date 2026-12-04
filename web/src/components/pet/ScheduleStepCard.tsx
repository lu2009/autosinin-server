import {
  ArrowDown,
  ArrowUp,
  ChevronDown,
  ChevronUp,
  Copy,
  GripVertical,
  Trash2,
} from 'lucide-react';
import type { PetCatalogSnapshotDto, PetScheduleStepDto } from '../../api';
import { SegmentedControl } from '../ui/SegmentedControl';
import { Switch } from '../ui/Switch';
import {
  C,
  durationText,
  kindLabel,
  kindTint,
  scheduleGoalText,
  scheduleGroupText,
  scheduleItemText,
} from './petUtils';
import {
  COUNT_PRESETS,
  MINUTE_PRESETS,
  type ScheduleCareerOptions,
  type ScheduleLiveProgress,
} from './scheduleUtils';

interface ScheduleStepCardProps {
  step: PetScheduleStepDto;
  idx: number;
  isLast: boolean;
  isExpanded: boolean;
  isDragging: boolean;
  catalog?: PetCatalogSnapshotDto;
  careerOptions: ScheduleCareerOptions;
  liveProgress?: ScheduleLiveProgress;
  onToggleExpand: () => void;
  onUpdate: (patch: Partial<PetScheduleStepDto>) => void;
  onMove: (delta: -1 | 1) => void;
  onDuplicate: () => void;
  onRemove: () => void;
  onDragStart: () => void;
  onDrop: () => void;
  onDragEnd: () => void;
}

export function ScheduleStepCard({
  step,
  idx,
  isLast,
  isExpanded,
  isDragging,
  catalog,
  careerOptions,
  liveProgress,
  onToggleExpand,
  onUpdate,
  onMove,
  onDuplicate,
  onRemove,
  onDragStart,
  onDrop,
  onDragEnd,
}: ScheduleStepCardProps) {
  const tint = kindTint(step.kind);
  const count = liveProgress?.stepCount[step.id] ?? 0;
  const mins = liveProgress?.stepMinutes[step.id] ?? 0;
  const active =
    Boolean(liveProgress?.enabled) && idx === liveProgress?.cursor && !liveProgress?.finished;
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
      className="rounded-[16px] transition-colors"
      style={{
        background: C.surface,
        border: `1px solid ${isExpanded ? C.accent : active ? tint : C.line}`,
        opacity: isDragging ? 0.55 : step.enabled ? 1 : 0.58,
      }}
      draggable={!isExpanded}
      onDragStart={onDragStart}
      onDragOver={(e) => e.preventDefault()}
      onDrop={(e) => {
        e.preventDefault();
        onDrop();
      }}
      onDragEnd={onDragEnd}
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

        <button type="button" className="min-w-0 flex-1 text-left" onClick={onToggleExpand}>
          <div className="flex items-center gap-1.5">
            <span
              className="tabular-nums inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-full text-[12px] font-semibold"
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
                className="ui-pill shrink-0 !py-0.5 text-[12px]"
                style={{
                  background: `color-mix(in srgb, ${tint} 14%, transparent)`,
                  color: tint,
                }}
              >
                进行中
              </span>
            )}
          </div>
          <div
            className="mt-0.5 flex flex-wrap items-center gap-x-2 pl-6 text-[12px]"
            style={{ color: C.muted }}
          >
            <span className="truncate">
              {scheduleItemText(step)} · {scheduleGoalText(step)}
            </span>
            {liveProgress && (
              <span className="tabular-nums shrink-0" style={{ color: active ? tint : C.faint }}>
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
            onChange={(checked) => onUpdate({ enabled: checked })}
          />
          <button
            type="button"
            aria-label={isExpanded ? '收起步骤' : '展开编辑步骤'}
            className="rounded-lg p-1 transition-colors"
            style={{ color: C.muted }}
            onClick={onToggleExpand}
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
        <div className="space-y-3 border-t px-3.5 pb-3.5 pt-3" style={{ borderColor: C.line }}>
          <div>
            <div className="mb-1.5 text-[12px] font-medium" style={{ color: C.muted }}>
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
                onUpdate({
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

          <div
            className={`grid gap-2.5 ${step.kind === 'adventure' ? 'grid-cols-1' : 'grid-cols-1 sm:grid-cols-2'}`}
          >
            {step.kind === 'work' && (
              <label className="block text-[12px]" style={{ color: C.muted }}>
                去哪打工
                <select
                  className="ui-input mt-1"
                  value={step.career}
                  onChange={(e) => {
                    const nextCareer = Number(e.target.value);
                    const found = careerOptions.map.get(nextCareer);
                    onUpdate({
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
              <label className="block text-[12px]" style={{ color: C.muted }}>
                加哪个属性
                <select
                  className="ui-input mt-1"
                  value={step.attr}
                  onChange={(e) => onUpdate({ attr: e.target.value, itemName: '', sub: 0, dur: 0 })}
                >
                  <option value="">任意属性</option>
                  <option value="力量">力量</option>
                  <option value="智力">智力</option>
                  <option value="魅力">魅力</option>
                  <option value="随机">随机</option>
                </select>
              </label>
            )}

            <label className="block text-[12px]" style={{ color: C.muted }}>
              做哪一条
              {filteredItems.length === 0 ? (
                <div className="mt-1 rounded-xl px-3 py-2 text-[12px]" style={{ background: C.sunken }}>
                  暂无目录，按「自动选最划算的」执行（可点顶部刷新目录）。
                </div>
              ) : (
                <select
                  className="ui-input mt-1"
                  value={filteredItems.some((it) => it.name === step.itemName) ? step.itemName : ''}
                  onChange={(e) => {
                    const name = e.target.value;
                    const item = filteredItems.find((it) => it.name === name);
                    if (!item) {
                      onUpdate({ itemName: '', sub: 0, dur: 0 });
                      return;
                    }
                    onUpdate({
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
            <div className="text-[12px] font-medium" style={{ color: C.muted }}>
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
                onUpdate({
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
                      onClick={() => onUpdate({ n: preset })}
                      className="tabular-nums rounded-full px-2.5 py-1 text-[12px] font-medium transition-colors"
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
                    className="ui-input tabular-nums !w-[76px] !py-1 text-center"
                    min={step.goal === 'minutes' ? 5 : 1}
                    max={step.goal === 'minutes' ? 720 : 99}
                    value={step.n}
                    onChange={(e) => onUpdate({ n: Number(e.target.value) })}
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
              onClick={() => onMove(-1)}
              disabled={idx === 0}
            >
              <ArrowUp className="mr-0.5 inline h-3 w-3" />
              上移
            </button>
            <button
              type="button"
              className="rounded-lg px-2 py-1 disabled:opacity-40"
              style={{ background: C.sunken }}
              onClick={() => onMove(1)}
              disabled={isLast}
            >
              <ArrowDown className="mr-0.5 inline h-3 w-3" />
              下移
            </button>
            <button
              type="button"
              className="rounded-lg px-2 py-1"
              style={{ background: C.sunken }}
              onClick={onDuplicate}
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
              onClick={onRemove}
            >
              <Trash2 className="mr-0.5 inline h-3 w-3" />
              删除
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
