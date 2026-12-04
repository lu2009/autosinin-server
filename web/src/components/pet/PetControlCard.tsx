import { ChevronRight, Flame, SlidersHorizontal } from 'lucide-react';
import type { PetConfigDto, PetOverviewDto } from '../../api';
import { SegmentedControl } from '../ui/SegmentedControl';
import { buildCareerOptions, durationMinutes } from './petUtils';
import type { PetGoalKey, PetModeKey } from './petViewModels';

interface PetControlCardProps {
  pet: PetOverviewDto;
  mode: PetModeKey;
  goalKey: PetGoalKey;
  attr: string;
  opsCount: number;
  onApply: (patch: Partial<PetConfigDto>) => void;
  onOpenScheduleEditor: () => void;
  onOpenOpsDrawer: () => void;
  onOpenSettingsDrawer: () => void;
}

export function PetControlCard({
  pet,
  mode,
  goalKey,
  attr,
  opsCount,
  onApply,
  onOpenScheduleEditor,
  onOpenOpsDrawer,
  onOpenSettingsDrawer,
}: PetControlCardProps) {
  const cfg = pet.config;
  const scheduleCfg = cfg.schedule ?? { enabled: false, wrap: 'loop', steps: [], rules: [] };
  const adventureCatalog = pet.catalog?.adventures ?? [];
  const careerOptions = buildCareerOptions(pet.catalog);

  const modeDetail =
    mode === 'auto'
      ? '按下面选的目标算出今天的最优安排，每做完一趟重新算。'
      : mode === 'only'
        ? '不学习、不打工，只刷冒险；刷哪个在下面选。'
        : '按你排好的顺序做，做完一步进下一步。';
  const goalDetail =
    goalKey === 'gold'
      ? '今天以攒金币为主，冒险金币也算在内。'
      : goalKey === 'points'
        ? '今天以攒工分为主，但最终金币不能比早上少；按当时折扣算净亏钱的工不排。'
        : '今天以练属性为主，但最终金币不能比早上少。';

  return (
    <section className="ui-surface flex flex-col justify-between p-5">
      <div className="space-y-4">
        <div className="flex items-center justify-between">
          <h3 className="text-[14px] font-semibold text-[var(--label-primary)]">托管方式</h3>
          <span className="text-[12px] text-[var(--label-tertiary)]">
            {mode === 'auto' ? '实时最优' : mode === 'only' ? '纯冒险' : '按排班执行'}
          </span>
        </div>

        <SegmentedControl
          fullWidth
          value={mode}
          onChange={(v) => {
            if (v === 'custom') {
              if (scheduleCfg.steps.length === 0) return;
              onApply({ schedule: { ...scheduleCfg, enabled: true } });
              return;
            }
            onApply(
              v === 'only'
                ? {
                    schedule: { ...scheduleCfg, enabled: false },
                    advMode: 'only',
                    workEnabled: true,
                    studyEnabled: true,
                    adventureEnabled: true,
                  }
                : {
                    schedule: { ...scheduleCfg, enabled: false },
                    advMode: 'auto',
                    workEnabled: true,
                    studyEnabled: true,
                    adventureEnabled: true,
                  },
            );
          }}
          options={[
            { value: 'auto', label: '最优调度' },
            { value: 'only', label: '只冒险' },
            { value: 'custom', label: '排班', disabled: scheduleCfg.steps.length === 0 },
          ]}
        />
        <div className="flex items-center justify-between gap-2 px-0.5 text-[12px] text-[var(--label-secondary)]">
          <span>{modeDetail}</span>
          {scheduleCfg.steps.length === 0 && mode !== 'custom' && (
            <button
              type="button"
              onClick={onOpenScheduleEditor}
              className="shrink-0 font-medium text-[var(--tint-blue)] hover:underline"
            >
              去排班
            </button>
          )}
        </div>

        {mode === 'auto' && (
          <div className="space-y-2.5">
            <SegmentedControl
              fullWidth
              value={goalKey}
              onChange={(k) =>
                onApply({
                  goal: k === 'points' ? 'POINTS' : k === 'attr' ? 'ATTR' : 'GOLD',
                })
              }
              options={[
                { value: 'gold', label: '金币优先' },
                { value: 'points', label: '工分优先' },
                { value: 'attr', label: '属性优先' },
              ]}
            />
            <p className="px-0.5 text-[12px] text-[var(--label-tertiary)]">{goalDetail}</p>

            {goalKey === 'attr' && (
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-[11px] bg-[var(--bg-sunken)] px-3 py-2.5">
                <span className="text-[12px] font-medium text-[var(--label-secondary)]">
                  练什么
                </span>
                <div className="flex flex-wrap items-center gap-1.5">
                  {(['力量', '智力', '魅力', '均衡'] as const).map((a) => {
                    const selected = a === '均衡' ? attr === '均衡' || attr === '任意' : attr === a;
                    return (
                      <button
                        key={a}
                        type="button"
                        onClick={() =>
                          onApply({
                            balancedStudy: a === '均衡',
                            studyAttr: a === '均衡' ? '' : a,
                          })
                        }
                        className={`rounded-full px-3 py-1 text-[12px] transition-all active:scale-[0.96] ${
                          selected
                            ? 'bg-[var(--tint-blue-soft)] font-semibold text-[var(--tint-blue)] ring-1 ring-[var(--tint-blue)]/25 shadow-2xs'
                            : 'bg-[var(--bg-surface)] font-medium text-[var(--label-secondary)] hover:text-[var(--label-primary)]'
                        }`}
                      >
                        {a}
                      </button>
                    );
                  })}
                </div>
              </div>
            )}

            {goalKey === 'points' && (
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-[11px] bg-[var(--bg-sunken)] px-3 py-2.5">
                <span className="text-[12px] font-medium text-[var(--label-secondary)]">
                  去哪打工
                </span>
                <select
                  aria-label="去哪打工"
                  value={String(cfg.preferCareerType || 0)}
                  onChange={(e) => onApply({ preferCareerType: Number(e.target.value) })}
                  className="rounded-[9px] border border-[var(--line-subtle)] bg-[var(--bg-surface)] px-3 py-1.5 text-[13px] font-medium text-[var(--label-primary)] outline-none focus:border-[var(--tint-blue)]"
                >
                  {careerOptions.map((o) => (
                    <option key={o.value} value={o.value}>
                      {o.value === '0' ? '自动' : o.label}
                    </option>
                  ))}
                  {cfg.preferCareerType > 0 &&
                    !careerOptions.some((o) => o.value === String(cfg.preferCareerType)) && (
                      <option value={String(cfg.preferCareerType)}>
                        职业 #{cfg.preferCareerType}
                      </option>
                    )}
                </select>
              </div>
            )}
          </div>
        )}

        {mode === 'only' && (
          <div className="flex items-center justify-between gap-2 rounded-[11px] bg-[var(--bg-sunken)] px-3 py-2.5">
            <span className="text-[12px] font-medium text-[var(--label-secondary)]">刷哪个</span>
            {adventureCatalog.length > 0 ? (
              <select
                aria-label="刷哪个冒险"
                value={
                  adventureCatalog.some((item) => item.name === cfg.preferAdventureName) ||
                  !cfg.preferAdventureName
                    ? cfg.preferAdventureName
                    : '__custom__'
                }
                onChange={(e) => {
                  const v = e.target.value;
                  if (v === '__custom__') return;
                  onApply({ preferAdventureName: v });
                }}
                className="rounded-[9px] border border-[var(--line-subtle)] bg-[var(--bg-surface)] px-3 py-1.5 text-[13px] font-medium text-[var(--label-primary)] outline-none focus:border-[var(--tint-blue)]"
              >
                <option value="">自动</option>
                {adventureCatalog.map((item) => (
                  <option key={item.name} value={item.name}>
                    {item.name} · {durationMinutes(item.durationMin)}
                  </option>
                ))}
                {cfg.preferAdventureName &&
                  !adventureCatalog.some((item) => item.name === cfg.preferAdventureName) && (
                    <option value="__custom__">{cfg.preferAdventureName}</option>
                  )}
              </select>
            ) : (
              <span className="text-[12px] text-[var(--label-tertiary)]">
                {cfg.preferAdventureName || '自动（尚未拉取冒险目录）'}
              </span>
            )}
          </div>
        )}

        {mode === 'custom' && (
          <div className="flex items-center justify-between rounded-[11px] bg-[var(--bg-sunken)] px-3.5 py-2.5 text-[12px] text-[var(--label-secondary)]">
            <span>
              第 {(pet.scheduleRound ?? 0) + 1} 轮 · 共 {scheduleCfg.steps.length} 步
            </span>
            <button
              type="button"
              onClick={onOpenScheduleEditor}
              className="font-semibold text-[var(--tint-blue)] hover:underline"
            >
              编辑排班
            </button>
          </div>
        )}
      </div>

      <div className="mt-5 divide-y divide-[var(--line-subtle)] overflow-hidden rounded-[12px] border border-[var(--line-subtle)] bg-[var(--bg-canvas)]/50">
        <button
          type="button"
          onClick={onOpenOpsDrawer}
          className="flex w-full items-center gap-3 px-3.5 py-2.5 text-left transition-colors hover:bg-[var(--bg-hover)]"
        >
          <Flame className="h-4 w-4 shrink-0 text-[var(--tint-orange)]" />
          <span className="min-w-0 flex-1 text-[13px] font-medium text-[var(--label-primary)]">
            火花与诊断
          </span>
          <span className="tabular-nums text-[12px] text-[var(--label-secondary)]">
            {opsCount > 0 ? `${opsCount} 项待处理` : '全部正常'}
          </span>
          <ChevronRight className="h-4 w-4 shrink-0 text-[var(--label-tertiary)]" />
        </button>

        <button
          type="button"
          onClick={onOpenSettingsDrawer}
          className="flex w-full items-center gap-3 px-3.5 py-2.5 text-left transition-colors hover:bg-[var(--bg-hover)]"
        >
          <SlidersHorizontal className="h-4 w-4 shrink-0 text-[var(--tint-blue)]" />
          <span className="min-w-0 flex-1 text-[13px] font-medium text-[var(--label-primary)]">
            高级设置与排班
          </span>
          <span className="text-[12px] text-[var(--label-secondary)]">策略与排班</span>
          <ChevronRight className="h-4 w-4 shrink-0 text-[var(--label-tertiary)]" />
        </button>
      </div>
    </section>
  );
}
