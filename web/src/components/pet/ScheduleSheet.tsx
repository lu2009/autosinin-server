import { useEffect, useState } from 'react';
import { RefreshCw, Save } from 'lucide-react';
import { PetOverviewDto, PetScheduleDto } from '../../api';
import { ConfirmDialog } from '../ui/ConfirmDialog';
import { C, SCHEDULE_TEMPLATES, kindLabel, ruleSentenceText, scheduleGoalText, scheduleGroupText, scheduleItemText } from './petUtils';
import { PetSheet } from './PetPrimitives';
import { ScheduleEditor } from './ScheduleEditor';

export function ScheduleSheet({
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
  const [confirmAction, setConfirmAction] = useState<'close' | 'cancel' | null>(null);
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
          <div className="flex gap-2 border-t px-5 py-4" style={{ borderColor: C.line, background: 'var(--aev-raised)' }}>
            <button
              type="button"
              className="aev-btn aev-btn-secondary"
              onClick={() => {
                if (dirty) {
                  setConfirmAction('cancel');
                  return;
                }
                setEditing(false);
              }}
            >
              取消
            </button>
            <button type="button" className="aev-btn aev-btn-primary flex-1" onClick={save} disabled={saving || !dirty}>
              {saving ? <RefreshCw className="h-4 w-4 animate-spin" /> : <Save className="h-4 w-4" />}
              保存排班
            </button>
          </div>
        </PetSheet>
      ) : (
        <PetSheet title="排班" subtitle="按顺序做，做完一步进下一步。" onClose={close}>
          <div className="aev-scroll flex-1 overflow-y-auto px-5 pb-10">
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
                      className="rounded-[16px] px-3 py-2 text-left"
                      style={{ background: C.sunken, border: `1px solid ${C.line}` }}
                    >
                      <div className="text-[13px] font-medium">{tpl.name}</div>
                      <div className="mt-0.5 text-[11px]" style={{ color: C.muted }}>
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
              const active = i === pet.scheduleCursor && !pet.scheduleFinished;
              const done = step.goal === 'minutes' ? mins : count;
              return (
                <div
                  key={step.id}
                  className="mt-2 rounded-[20px] px-4 py-3"
                  style={{ background: C.surface, border: `1px solid ${active ? C.accent : C.line}`, opacity: step.enabled ? 1 : 0.5 }}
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
                      <span className="aev-pill shrink-0" style={{ background: `color-mix(in srgb, ${C.accent} 14%, transparent)`, color: C.accent }}>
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
                  <div key={r.id} className="flex items-center gap-2 border-b py-2 text-[12px] last:border-b-0" style={{ borderColor: C.line }}>
                    <span>{ruleSentenceText(r)}</span>
                  </div>
                ))}
              </>
            )}
          </div>
        </PetSheet>
      )}

      <ConfirmDialog
        open={confirmAction !== null}
        title="放弃未保存的排班修改？"
        description="关闭或退出编辑后，未保存的步骤与规则修改将会丢失。"
        confirmText="放弃修改"
        danger
        onCancel={() => setConfirmAction(null)}
        onConfirm={() => {
          const action = confirmAction;
          setConfirmAction(null);
          if (action === 'close') onClose();
          else setEditing(false);
        }}
      />
    </>
  );
}
