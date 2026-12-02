import { useEffect, useState } from 'react';
import { RotateCcw, Save } from 'lucide-react';
import { PetOverviewDto, PetScheduleDto } from '../../api';
import { Button } from '../ui/Button';
import { ConfirmDialog } from '../ui/ConfirmDialog';
import { SegmentedControl } from '../ui/SegmentedControl';
import { C, SCHEDULE_TEMPLATES, kindLabel, kindTint, ruleSentenceText, scheduleGoalText, scheduleGroupText, scheduleItemText } from './petUtils';
import { PetSheet } from './PetPrimitives';
import { ScheduleEditor } from './ScheduleEditor';

export function ScheduleSheet({
  pet,
  onClose,
  startEditing,
  onSaveSchedule,
  onRefreshCatalog,
  onResetSchedule,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  startEditing: boolean;
  onSaveSchedule: (next: PetScheduleDto) => Promise<void>;
  onRefreshCatalog: () => Promise<void>;
  onResetSchedule?: () => Promise<void>;
}) {
  const initial = pet.config.schedule ?? { enabled: false, wrap: 'loop', steps: [], rules: [] };
  const [editing, setEditing] = useState(startEditing);
  const [draft, setDraft] = useState<PetScheduleDto>(initial);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const [confirmAction, setConfirmAction] = useState<'close' | 'cancel' | 'reset' | null>(null);
  const [resetting, setResetting] = useState(false);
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
    if (dirty) {
      setConfirmAction('close');
      return;
    }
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

  const schedule = pet.config.schedule ?? { enabled: false, wrap: 'loop', steps: [], rules: [] };
  const steps = schedule.steps ?? [];
  const rules = schedule.rules ?? [];
  const nonScheduleModeLabel =
    pet.config.advMode === 'only' ||
    (!pet.config.workEnabled && !pet.config.studyEnabled && pet.config.adventureEnabled)
      ? '只冒险'
      : '最优调度';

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
    <>
      {editing ? (
        <PetSheet title="编辑排班" subtitle="按顺序做，做完一步进下一步。" onClose={close}>
          <div className="aev-scroll flex-1 overflow-y-auto px-5 pb-6">
            <ScheduleEditor schedule={draft} catalog={pet.catalog} onRefreshCatalog={onRefreshCatalog} onChange={setDraft} />
          </div>
          {error && (
            <div className="mx-5 mb-2 rounded-xl px-3 py-2 text-[12px]" style={{ background: `color-mix(in srgb, ${C.danger} 10%, transparent)`, color: C.danger }}>
              保存失败：{error}
            </div>
          )}
          <div className="flex gap-2 border-t border-[var(--line-subtle)] bg-[var(--bg-elevated)] px-5 py-4">
            <Button
              variant="secondary"
              size="md"
              onClick={() => {
                if (dirty) {
                  setConfirmAction('cancel');
                  return;
                }
                setEditing(false);
              }}
            >
              取消
            </Button>
            <Button
              variant="primary"
              size="md"
              loading={saving}
              disabled={!dirty}
              icon={<Save className="h-4 w-4" />}
              onClick={save}
              className="flex-1"
            >
              保存排班
            </Button>
          </div>
        </PetSheet>
      ) : (
        <PetSheet title="排班" subtitle="按顺序做，做完一步进下一步。" onClose={close}>
          <div className="aev-scroll flex-1 overflow-y-auto px-5 pb-10">
            <div className="mt-3 rounded-[14px] px-4 py-4" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
              <div className="text-[15px] font-semibold">{schedule.enabled ? '正在按排班干活' : '排班未启用'}</div>
              <div className="mt-1 text-[12px]" style={{ color: C.muted }}>
                {schedule.enabled ? '主页「托管方式」选的是排班。' : `现在按「${nonScheduleModeLabel}」干活。`}
              </div>
              {!schedule.enabled && steps.length > 0 && (
                <Button
                  variant="primary"
                  size="sm"
                  loading={saving}
                  onClick={() => savePatch({ enabled: true })}
                  className="mt-3"
                >
                  改用排班干活
                </Button>
              )}
            </div>

            <div className="aev-section-label px-1 pb-2 pt-5">跑完一轮后</div>
            <SegmentedControl
              fullWidth
              value={schedule.wrap === 'stop' ? 'stop' : 'loop'}
              onChange={(next) => {
                if (!saving && next !== schedule.wrap) void savePatch({ wrap: next });
              }}
              options={[
                { value: 'loop', label: '回到第一步继续', disabled: saving },
                { value: 'stop', label: '停下来等明天', disabled: saving },
              ]}
            />

            <div className="flex items-end justify-between pb-2 pt-5">
              <div>
                <div className="aev-section-label px-1">{steps.length === 0 ? '步骤' : `步骤 · ${steps.length}`}</div>
                {schedule.enabled && !pet.scheduleFinished && steps.length > 0 && (
                  <div className="mt-0.5 px-1 text-[12px]" style={{ color: C.accent }}>
                    第 {Math.min(pet.scheduleCursor + 1, steps.length)} 步进行中
                  </div>
                )}
              </div>
              <div className="flex items-center gap-3 pb-0.5">
                {onResetSchedule && steps.length > 0 && (
                  <button
                    type="button"
                    disabled={resetting}
                    className="inline-flex items-center gap-1 text-[12.5px] font-medium disabled:opacity-50"
                    style={{ color: C.muted }}
                    onClick={() => setConfirmAction('reset')}
                  >
                    <RotateCcw className="h-3.5 w-3.5" />
                    {resetting ? '重置中…' : '重置游标'}
                  </button>
                )}
                <button type="button" className="text-[13px] font-medium" style={{ color: C.accent }} onClick={beginEdit}>
                  编辑排班
                </button>
              </div>
            </div>

            {error && (
              <div className="mb-2 rounded-xl px-3 py-2 text-[12px]" style={{ background: `color-mix(in srgb, ${C.danger} 10%, transparent)`, color: C.danger }}>
                保存失败：{error}
              </div>
            )}

            {steps.length === 0 && (
              <div className="rounded-[14px] px-4 py-5" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
                <div className="text-center">
                  <div className="text-[15px] font-semibold">还没有排班</div>
                  <div className="mt-1 text-[12px]" style={{ color: C.muted }}>
                    从一个模板开始，再按需要改。
                  </div>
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
                      className="rounded-[12px] px-3 py-2 text-left"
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
            )}

            {steps.map((step, i) => {
              const count = (pet.scheduleStepCount ?? {})[step.id] ?? 0;
              const mins = (pet.scheduleStepMinutes ?? {})[step.id] ?? 0;
              const active = schedule.enabled && i === pet.scheduleCursor && !pet.scheduleFinished;
              const done = step.goal === 'minutes' ? mins : count;
              const tint = kindTint(step.kind);
              return (
                <div
                  key={step.id}
                  className="mt-2 rounded-[20px] px-4 py-3"
                  style={{ background: C.surface, border: `1px solid ${active ? tint : C.line}`, opacity: step.enabled ? 1 : 0.5 }}
                >
                  <div className="flex items-start gap-2">
                    <span className="aev-tnum mt-0.5 text-[12px]" style={{ color: C.muted }}>
                      {i + 1}
                    </span>
                    <div className="min-w-0 flex-1">
                      <div className="truncate text-[13px] font-medium">
                        {kindLabel(step.kind)} · {scheduleGroupText(step)}
                      </div>
                      <div className="mt-0.5 truncate text-[12px]" style={{ color: C.muted }}>
                        {scheduleItemText(step)} · {scheduleGoalText(step)}
                      </div>
                    </div>
                    {active ? (
                      <span className="aev-pill shrink-0" style={{ background: `color-mix(in srgb, ${tint} 14%, transparent)`, color: tint }}>
                        进行中
                      </span>
                    ) : !step.enabled ? (
                      <span className="aev-pill shrink-0" style={{ background: C.sunken, color: C.muted }}>
                        已禁用
                      </span>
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
                        style={{ width: `${Math.max(0, Math.min(100, (done / step.n) * 100))}%`, background: active ? tint : C.muted }}
                      />
                    </div>
                  )}
                </div>
              );
            })}

            <div className="aev-section-label px-1 pb-2 pt-5">做不了的时候</div>
            <div className="rounded-[14px] px-4 py-2" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
              {rules.length === 0 ? (
                <div className="py-2 text-[12px]" style={{ color: C.muted }}>
                  没有规则时：当前这步做不了，就跳到下一步。
                </div>
              ) : (
                rules.map((r) => (
                  <div key={r.id} className="flex items-center gap-2 border-b py-2 text-[12px] last:border-b-0" style={{ borderColor: C.line }}>
                    <span>{ruleSentenceText(r)}</span>
                  </div>
                ))
              )}
            </div>
            <div className="mt-2 px-1 text-[12px]" style={{ color: C.muted }}>
              规则从上往下匹配，第一条命中的生效。喂食洗澡永远优先，不用写进排班。
            </div>
          </div>
        </PetSheet>
      )}

      <ConfirmDialog
        open={confirmAction !== null}
        title={confirmAction === 'reset' ? '重置排班游标？' : '放弃未保存的排班修改？'}
        description={
          confirmAction === 'reset'
            ? '将清空本轮步骤进度，从第 1 步第 1 轮重新开始执行排班。'
            : '关闭或退出编辑后，未保存的步骤与规则修改将会丢失。'
        }
        confirmText={confirmAction === 'reset' ? '确认重置' : '放弃修改'}
        danger
        onCancel={() => setConfirmAction(null)}
        onConfirm={() => {
          const action = confirmAction;
          setConfirmAction(null);
          if (action === 'reset') {
            if (!onResetSchedule) return;
            setResetting(true);
            setError('');
            void onResetSchedule()
              .catch((e) => setError(e instanceof Error ? e.message : String(e)))
              .finally(() => setResetting(false));
          } else if (action === 'close') {
            onClose();
          } else {
            setEditing(false);
          }
        }}
      />
    </>
  );
}
