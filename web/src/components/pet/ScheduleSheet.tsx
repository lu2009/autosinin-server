import { useEffect, useMemo, useState } from 'react';
import { RefreshCw, RotateCcw, Save } from 'lucide-react';
import { PetOverviewDto, PetScheduleDto } from '../../api';
import { Button } from '../ui/Button';
import { ConfirmDialog } from '../ui/ConfirmDialog';
import { SegmentedControl } from '../ui/SegmentedControl';
import { Switch } from '../ui/Switch';
import { C } from './petUtils';
import { PetSheet } from './PetPrimitives';
import { ScheduleEditor } from './ScheduleEditor';

const EMPTY_SCHEDULE: PetScheduleDto = { enabled: false, wrap: 'loop', steps: [], rules: [] };

export function ScheduleSheet({
  pet,
  onClose,
  startEditing,
  onSaveSchedule,
  onRefreshCatalog,
  onResetSchedule,
  onDirtyChange,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  startEditing: boolean;
  onSaveSchedule: (next: PetScheduleDto) => Promise<void>;
  onRefreshCatalog: () => Promise<void>;
  onResetSchedule?: () => Promise<void>;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const savedSchedule = pet.config.schedule ?? EMPTY_SCHEDULE;
  const [draft, setDraft] = useState<PetScheduleDto>(savedSchedule);
  const [saving, setSaving] = useState(false);
  const [refreshingCatalog, setRefreshingCatalog] = useState(false);
  const [resetting, setResetting] = useState(false);
  const [error, setError] = useState('');
  const [confirmAction, setConfirmAction] = useState<'close' | 'reset' | null>(null);

  const savedJson = useMemo(() => JSON.stringify(savedSchedule), [savedSchedule]);
  const draftJson = useMemo(() => JSON.stringify(draft), [draft]);
  const dirty = draftJson !== savedJson;

  useEffect(() => {
    if (!dirty) setDraft(savedSchedule);
  }, [savedJson]);

  useEffect(() => {
    onDirtyChange?.(dirty);
    return () => {
      onDirtyChange?.(false);
    };
  }, [dirty, onDirtyChange]);

  useEffect(() => {
    if (!dirty) return;
    const handler = (e: BeforeUnloadEvent) => {
      e.preventDefault();
      e.returnValue = '';
    };
    window.addEventListener('beforeunload', handler);
    return () => window.removeEventListener('beforeunload', handler);
  }, [dirty]);

  const steps = draft.steps ?? [];
  const nonScheduleModeLabel =
    pet.config.advMode === 'only' ||
    (!pet.config.workEnabled && !pet.config.studyEnabled && pet.config.adventureEnabled)
      ? '只冒险'
      : '最优调度';

  const initialExpandedStep = useMemo(() => {
    if (!startEditing || steps.length === 0) return null;
    if (savedSchedule.enabled && !pet.scheduleFinished) {
      return Math.min(Math.max(0, pet.scheduleCursor), steps.length - 1);
    }
    return 0;
  }, []);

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
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSaving(false);
    }
  };

  const handleRefreshCatalog = async () => {
    setRefreshingCatalog(true);
    setError('');
    try {
      await onRefreshCatalog();
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setRefreshingCatalog(false);
    }
  };

  const statusSubtitle = draft.enabled
    ? steps.length === 0
      ? '已开启排班，添加至少 1 个启用步骤后生效。'
      : !pet.scheduleFinished && savedSchedule.enabled
        ? `第 ${Math.min(pet.scheduleCursor + 1, steps.length)}/${steps.length} 步进行中`
        : '保存后将按以下顺序接管主任务。'
    : `当前由「${nonScheduleModeLabel}」托管，打开开关即可改用排班。`;

  return (
    <>
      <PetSheet title="排班" subtitle="按顺序做，做完一步进下一步；点击步骤即可直接修改。" onClose={close}>
        <div className="ui-scroll flex-1 overflow-y-auto px-5 pb-8 pt-3">
          {/* 顶部全局控制卡 */}
          <div className="rounded-[16px] px-4 py-3.5" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            <div className="flex items-start justify-between gap-3">
              <div className="min-w-0">
                <div className="flex items-center gap-2.5">
                  <Switch
                    checked={draft.enabled}
                    ariaLabel="启用排班"
                    onChange={(enabled) => setDraft({ ...draft, enabled })}
                  />
                  <span className="text-[14px] font-semibold">
                    {draft.enabled ? '按排班干活' : '排班未启用'}
                  </span>
                </div>
                <div className="mt-1 text-[12px]" style={{ color: draft.enabled ? C.accent : C.muted }}>
                  {statusSubtitle}
                </div>
              </div>

              <div className="flex shrink-0 items-center gap-1.5">
                {onResetSchedule && (savedSchedule.steps?.length ?? 0) > 0 && (
                  <button
                    type="button"
                    disabled={resetting}
                    title="重置游标到第 1 步"
                    className="inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[12px] font-medium disabled:opacity-45"
                    style={{ background: C.sunken, color: C.muted }}
                    onClick={() => setConfirmAction('reset')}
                  >
                    <RotateCcw className="h-3.5 w-3.5" />
                    {resetting ? '重置中…' : '重置游标'}
                  </button>
                )}
                <button
                  type="button"
                  disabled={refreshingCatalog}
                  title="刷新职业、课程与冒险目录"
                  className="inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[12px] font-medium disabled:opacity-45"
                  style={{ background: C.sunken, color: C.muted }}
                  onClick={handleRefreshCatalog}
                >
                  <RefreshCw className={`h-3.5 w-3.5 ${refreshingCatalog ? 'animate-spin' : ''}`} />
                  {refreshingCatalog ? '刷新中…' : '刷新目录'}
                </button>
              </div>
            </div>

            <div className="mt-3 border-t pt-3" style={{ borderColor: C.line }}>
              <div className="mb-1.5 text-[12px] font-medium" style={{ color: C.muted }}>
                跑完一轮后
              </div>
              <SegmentedControl
                fullWidth
                value={draft.wrap === 'stop' ? 'stop' : 'loop'}
                onChange={(wrap) => setDraft({ ...draft, wrap })}
                options={[
                  { value: 'loop', label: '回到第一步继续' },
                  { value: 'stop', label: '停下来等明天' },
                ]}
              />
            </div>
          </div>

          {error && (
            <div
              className="mt-3 rounded-xl px-3 py-2 text-[12px]"
              style={{ background: `color-mix(in srgb, ${C.danger} 10%, transparent)`, color: C.danger }}
            >
              操作失败：{error}
            </div>
          )}

          {/* 统一的步骤 + 例外规则直接编辑区 */}
          <div className="mt-5">
            <ScheduleEditor
              schedule={draft}
              catalog={pet.catalog}
              onRefreshCatalog={handleRefreshCatalog}
              onChange={setDraft}
              initialExpandedStep={initialExpandedStep}
              liveProgress={{
                enabled: savedSchedule.enabled,
                cursor: pet.scheduleCursor,
                finished: pet.scheduleFinished,
                stepCount: pet.scheduleStepCount ?? {},
                stepMinutes: pet.scheduleStepMinutes ?? {},
              }}
            />
          </div>
        </div>

        {/* 底部按需浮现的保存栏 */}
        {dirty && (
          <div className="flex items-center gap-2 border-t border-[var(--line-subtle)] bg-[var(--bg-elevated)] px-5 py-3.5">
            <Button
              variant="secondary"
              size="md"
              disabled={saving}
              onClick={() => {
                setDraft(savedSchedule);
                setError('');
              }}
            >
              还原
            </Button>
            <Button
              variant="primary"
              size="md"
              loading={saving}
              icon={<Save className="h-4 w-4" />}
              onClick={save}
              className="flex-1"
            >
              保存排班
            </Button>
          </div>
        )}
      </PetSheet>

      <ConfirmDialog
        open={confirmAction !== null}
        title={confirmAction === 'reset' ? '重置排班游标？' : '放弃未保存的排班修改？'}
        description={
          confirmAction === 'reset'
            ? '将清空本轮步骤进度，从第 1 步第 1 轮重新开始执行排班。'
            : '关闭后，未保存的步骤与规则修改将会丢失。'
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
          } else {
            onClose();
          }
        }}
      />
    </>
  );
}
