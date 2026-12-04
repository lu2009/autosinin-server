import { useMemo, useState } from 'react';
import {
  AlertCircle,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Clock3,
  Cloud,
  Play,
  RefreshCw,
  Sparkles,
} from 'lucide-react';
import type {
  AccountDto,
  LedgerEntryDto,
  StatusTaskDto,
  TaskAllowlistDto,
  TaskMetaDto,
  TaskRunDto,
} from '../../api';
import { Badge, type BadgeTone } from '../ui/Badge';
import { Button } from '../ui/Button';
import { GroupedList } from '../ui/GroupedList';
import { SegmentedControl } from '../ui/SegmentedControl';
import { Switch } from '../ui/Switch';

type TaskFilter = 'all' | 'todo' | 'done' | 'failed';

export function formatAccountTime(value?: number) {
  if (!value) return '—';
  return new Date(value).toLocaleString('zh-CN', {
    month: 'numeric',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

function taskStateMeta(state?: string): {
  label: string;
  tone: BadgeTone;
  bg: string;
  fg: string;
  Icon: typeof Sparkles;
} {
  switch (state) {
    case 'DONE':
      return {
        label: '已完成',
        tone: 'neutral',
        bg: 'var(--bg-sunken)',
        fg: 'var(--tint-green-text)',
        Icon: CheckCircle2,
      };
    case 'PENDING':
      return {
        label: '待对账',
        tone: 'warning',
        bg: 'var(--tint-orange-soft)',
        fg: 'var(--tint-orange-text)',
        Icon: Clock3,
      };
    case 'FAILED':
      return {
        label: '失败',
        tone: 'danger',
        bg: 'var(--tint-red-soft)',
        fg: 'var(--tint-red-text)',
        Icon: AlertCircle,
      };
    case 'SKIPPED':
      return {
        label: '已跳过',
        tone: 'neutral',
        bg: 'var(--bg-sunken)',
        fg: 'var(--label-tertiary)',
        Icon: Sparkles,
      };
    default:
      return {
        label: '未运行',
        tone: 'neutral',
        bg: 'var(--bg-sunken)',
        fg: 'var(--label-secondary)',
        Icon: Sparkles,
      };
  }
}

interface AccountTasksTabProps {
  account: AccountDto;
  tasks: TaskMetaDto[];
  ledger: LedgerEntryDto[];
  remoteStatus?: StatusTaskDto[];
  remoteError: Error | null;
  allowlist?: TaskAllowlistDto;
  latestRun?: TaskRunDto;
  runningKey: string | null;
  reconciling: boolean;
  onToggleTasks: (enabled: boolean) => void;
  onRunAll: (force: boolean) => void;
  onRunSingle: (taskKey: string) => void;
  onReconcile: () => void;
  onToggleAllow: (taskKey: string, next: boolean) => void;
  onRefreshRemote: () => void;
}

export function AccountTasksTab({
  account,
  tasks,
  ledger,
  remoteStatus,
  remoteError,
  allowlist,
  latestRun,
  runningKey,
  reconciling,
  onToggleTasks,
  onRunAll,
  onRunSingle,
  onReconcile,
  onToggleAllow,
  onRefreshRemote,
}: AccountTasksTabProps) {
  const [remoteExpanded, setRemoteExpanded] = useState(false);
  const [taskFilter, setTaskFilter] = useState<TaskFilter>('all');

  const ledgerByKey = useMemo(
    () => new Map(ledger.map((entry) => [entry.taskKey, entry])),
    [ledger],
  );
  const allowed = useMemo(
    () => new Set(allowlist?.allowed ?? tasks.map((t) => t.key)),
    [allowlist?.allowed, tasks],
  );
  const progressPct = account.totalCount
    ? Math.min(100, Math.round((account.doneCount / account.totalCount) * 100))
    : 0;
  const remoteDoneCount = (remoteStatus ?? []).filter((item) => item.done).length;

  const filteredTasks = useMemo(() => {
    if (taskFilter === 'all') return tasks;
    return tasks.filter((task) => {
      const state = ledgerByKey.get(task.key)?.state;
      if (taskFilter === 'done') return state === 'DONE';
      if (taskFilter === 'failed') return state === 'FAILED';
      return state !== 'DONE';
    });
  }, [tasks, ledgerByKey, taskFilter]);

  const ringRadius = 34;
  const ringCircumference = 2 * Math.PI * ringRadius;
  const ringOffset = ringCircumference * (1 - progressPct / 100);
  const ringColor = progressPct === 100 ? 'var(--tint-green)' : 'var(--tint-blue)';

  return (
    <>
      {/* Self-Contained Daily Tasks Hero Control Card */}
      <section
        className="ui-hero relative overflow-hidden space-y-5 p-5 sm:p-6"
        style={{
          backgroundImage: `radial-gradient(circle at 12% 24%, color-mix(in srgb, ${ringColor} 9%, transparent) 0%, transparent 54%)`,
        }}
      >
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--line-subtle)] pb-4">
          <div className="flex flex-wrap items-center gap-3">
            <div>
              <div className="flex items-center gap-2">
                <h1 className="text-[16px] font-semibold tracking-tight text-[var(--label-primary)]">
                  每日任务
                </h1>
                <Badge tone={account.tasksEnabled ? 'neutral' : 'warning'} dot>
                  {account.tasksEnabled ? '自动运行中' : '已暂停'}
                </Badge>
              </div>
              <p className="mt-0.5 text-[12px] text-[var(--label-secondary)]">
                {account.dailyWindow ? `运行窗口 ${account.dailyWindow}` : '等待排定运行窗口'}
              </p>
            </div>
            <Switch
              checked={account.tasksEnabled}
              onChange={onToggleTasks}
              ariaLabel={account.tasksEnabled ? '暂停每日任务' : '开启每日任务'}
            />
          </div>

          <div className="flex items-center gap-2">
            <Button
              variant="secondary"
              size="sm"
              disabled={runningKey !== null}
              icon={<RefreshCw className="h-3.5 w-3.5" />}
              onClick={() => onRunAll(true)}
            >
              强制重跑
            </Button>
            <Button
              variant="primary"
              size="sm"
              loading={runningKey === '__all__'}
              disabled={runningKey !== null}
              icon={<Play className="h-3.5 w-3.5 fill-current" />}
              onClick={() => onRunAll(false)}
            >
              运行全部
            </Button>
          </div>
        </div>

        <div className="flex flex-col gap-5 sm:flex-row sm:items-center sm:justify-between">
          <div className="flex items-center gap-4">
            <div className="relative flex h-[84px] w-[84px] shrink-0 items-center justify-center">
              <svg className="-rotate-90" width="84" height="84" viewBox="0 0 84 84" aria-hidden="true">
                <circle
                  cx="42"
                  cy="42"
                  r={ringRadius}
                  fill="none"
                  stroke="var(--bg-sunken)"
                  strokeWidth="7"
                />
                <circle
                  cx="42"
                  cy="42"
                  r={ringRadius}
                  fill="none"
                  stroke={ringColor}
                  strokeWidth="7"
                  strokeLinecap="round"
                  strokeDasharray={ringCircumference}
                  strokeDashoffset={ringOffset}
                  style={{ transition: 'stroke-dashoffset 0.45s cubic-bezier(0.32, 0.72, 0, 1)' }}
                />
              </svg>
              <span className="tabular-nums absolute text-[16px] font-semibold tracking-tight text-[var(--label-primary)]">
                {progressPct}%
              </span>
            </div>

            <div>
              <p className="text-[12px] font-medium text-[var(--label-secondary)]">今日任务进度</p>
              <div className="tabular-nums mt-0.5 flex items-baseline gap-2">
                <span className="text-[28px] font-semibold leading-tight tracking-tight text-[var(--label-primary)]">
                  {account.doneCount}
                </span>
                <span className="text-[14px] text-[var(--label-secondary)]">
                  / {account.totalCount} 已完成
                </span>
              </div>
              <p className="mt-1 text-[12px] text-[var(--label-tertiary)]">
                {latestRun ? `最近执行 ${formatAccountTime(latestRun.createdAt)}` : '今日尚未运行记录'}
              </p>
            </div>
          </div>

          <div className="grid grid-cols-3 gap-2.5 sm:min-w-[280px]">
            <div className="rounded-[14px] bg-[var(--bg-sunken)]/75 px-3 py-2.5 text-center">
              <div className="tabular-nums text-[18px] font-semibold text-[var(--label-primary)]">
                {account.doneCount}
              </div>
              <div className="mt-0.5 text-[12px] text-[var(--label-secondary)]">已完成</div>
            </div>
            <div className="rounded-[14px] bg-[var(--bg-sunken)]/75 px-3 py-2.5 text-center">
              <div
                className="tabular-nums text-[18px] font-semibold"
                style={{
                  color: account.pendingCount > 0 ? 'var(--tint-orange-text)' : 'var(--label-primary)',
                }}
              >
                {account.pendingCount}
              </div>
              <div className="mt-0.5 text-[12px] text-[var(--label-secondary)]">待对账</div>
            </div>
            <div className="rounded-[14px] bg-[var(--bg-sunken)]/75 px-3 py-2.5 text-center">
              <div
                className="tabular-nums text-[18px] font-semibold"
                style={{
                  color: account.failedCount > 0 ? 'var(--tint-red-text)' : 'var(--label-primary)',
                }}
              >
                {account.failedCount}
              </div>
              <div className="mt-0.5 text-[12px] text-[var(--label-secondary)]">失败</div>
            </div>
          </div>
        </div>
      </section>

      {/* Daily Tasks Grouped List with Quick Filter */}
      <GroupedList
        title="自动任务列表"
        subtitle="开启开关纳入每日自动执行，点击右侧按钮可单次触发"
        trailing={
          <SegmentedControl
            value={taskFilter}
            onChange={setTaskFilter}
            options={[
              { value: 'all', label: '全部' },
              { value: 'todo', label: '未完成' },
              { value: 'done', label: '已完成' },
              {
                value: 'failed',
                label: '失败',
                badge: account.failedCount > 0 ? account.failedCount : undefined,
              },
            ]}
          />
        }
      >
        {filteredTasks.length === 0 ? (
          <div className="px-5 py-10 text-center text-[13px] text-[var(--label-tertiary)]">
            {tasks.length === 0 ? '暂无可运行任务' : '当前筛选下没有任务'}
          </div>
        ) : (
          filteredTasks.map((task) => {
            const entry = ledgerByKey.get(task.key);
            const enabled = allowed.has(task.key);
            const meta = taskStateMeta(entry?.state);
            const StatusIcon = meta.Icon;
            return (
              <div
                key={task.key}
                className="flex items-center gap-3.5 px-4 py-3.5 transition-colors hover:bg-[var(--bg-hover)] active:bg-[var(--bg-hover)] sm:px-5"
              >
                <div
                  className="ui-icon-badge h-9 w-9"
                  style={{ backgroundColor: meta.bg, color: meta.fg }}
                >
                  <StatusIcon className="h-4 w-4" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="truncate text-[14px] font-medium text-[var(--label-primary)]">
                      {task.title}
                    </span>
                    <Badge tone={meta.tone} dot={meta.tone !== 'neutral'}>
                      {meta.label}
                    </Badge>
                  </div>
                  <p className="mt-0.5 truncate text-[12px] text-[var(--label-secondary)]">
                    {task.category}
                    {entry?.detail ? ` · ${entry.detail}` : ''}
                  </p>
                </div>
                <Switch
                  checked={enabled}
                  onChange={(next) => onToggleAllow(task.key, next)}
                  ariaLabel={`${enabled ? '移出' : '加入'}每日计划：${task.title}`}
                />
                <Button
                  variant="secondary"
                  size="icon"
                  loading={runningKey === task.key}
                  disabled={runningKey !== null}
                  aria-label={`运行 ${task.title}`}
                  onClick={() => onRunSingle(task.key)}
                >
                  <Play className="h-3.5 w-3.5 fill-current" />
                </Button>
              </div>
            );
          })
        )}
      </GroupedList>

      {/* Integrated 0x9172 Remote Reconciliation Drawer/Accordion */}
      <GroupedList
        title="远端 0x9172 状态对账"
        subtitle={
          remoteError
            ? `读取失败：${remoteError.message}`
            : remoteStatus
              ? `远端已同步 ${remoteDoneCount} / ${remoteStatus.length} 项完成`
              : account.online
                ? '正在读取腾讯服务器任务状态…'
                : '账号离线，上线后可读取远端状态'
        }
        trailing={
          <div className="flex items-center gap-2">
            <Button
              variant="secondary"
              size="sm"
              loading={reconciling}
              icon={<RefreshCw className="h-3.5 w-3.5" />}
              onClick={onReconcile}
            >
              对账转正
            </Button>
            <Button
              variant="ghost"
              size="sm"
              icon={
                remoteExpanded ? (
                  <ChevronUp className="h-3.5 w-3.5" />
                ) : (
                  <ChevronDown className="h-3.5 w-3.5" />
                )
              }
              onClick={() => {
                if (!remoteExpanded) onRefreshRemote();
                setRemoteExpanded((v) => !v);
              }}
            >
              {remoteExpanded ? '收起明细' : '查看远端明细'}
            </Button>
          </div>
        }
      >
        {remoteExpanded ? (
          remoteError ? (
            <p className="px-5 py-6 text-center text-[13px] text-[var(--tint-red-text)]">
              读取失败：{remoteError.message}
            </p>
          ) : remoteStatus && remoteStatus.length > 0 ? (
            remoteStatus.map((item) => (
              <div
                key={item.id}
                className="flex items-center justify-between gap-4 px-4 py-3 sm:px-5"
              >
                <div className="min-w-0">
                  <p className="truncate text-[13px] font-medium text-[var(--label-primary)]">
                    {item.title}
                  </p>
                  <p className="mt-0.5 text-[12px] text-[var(--label-secondary)]">
                    ID {item.id}
                    {item.vipTask ? ' · VIP 任务' : ''}
                  </p>
                </div>
                <Badge tone={item.done ? 'success' : 'neutral'} dot={item.done}>
                  {item.done ? '已完成' : '未完成'}
                </Badge>
              </div>
            ))
          ) : (
            <p className="px-5 py-6 text-center text-[13px] text-[var(--label-tertiary)]">
              暂无远端明细
            </p>
          )
        ) : (
          <div className="flex items-center gap-2.5 px-4 py-3.5 text-[12px] text-[var(--label-secondary)] sm:px-5">
            <span className="ui-icon-badge h-7 w-7 bg-[var(--bg-sunken)] text-[var(--label-secondary)]">
              <Cloud className="h-3.5 w-3.5" />
            </span>
            <span>
              本地账本已自动与远端 0x9172 关联，需要核对每项原始状态时点击右侧「查看远端明细」。
            </span>
          </div>
        )}
      </GroupedList>
    </>
  );
}
