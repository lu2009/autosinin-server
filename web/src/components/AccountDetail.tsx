import { lazy, Suspense, useMemo, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Activity,
  Check,
  ChevronDown,
  ChevronUp,
  Cloud,
  Menu,
  MoreHorizontal,
  PawPrint,
  Play,
  RefreshCw,
  ShieldAlert,
  Sparkles,
  Trash2,
  UserRoundCheck,
  Wifi,
  WifiOff,
} from 'lucide-react';
import {
  AccountDto,
  LedgerEntryDto,
  StatusTaskDto,
  TaskAllowlistDto,
  TaskMetaDto,
  TaskRunDto,
} from '../api';
import { api } from '../api';
import { queryKeys } from '../lib/queryKeys';
import { QqAvatar } from './QqAvatar';
const PetPanel = lazy(() => import('./PetPanel').then((m) => ({ default: m.PetPanel })));
import { Badge, BadgeTone } from './ui/Badge';
import { Button } from './ui/Button';
import { DropdownMenu } from './ui/DropdownMenu';
import { GroupedList } from './ui/GroupedList';
import { SegmentedControl } from './ui/SegmentedControl';
import { Switch } from './ui/Switch';

export type AccountTabKey = 'tasks' | 'activity' | 'pet';

interface AccountDetailProps {
  account: AccountDto;
  tab: AccountTabKey;
  onTabChange: (tab: AccountTabKey) => void;
  tasks: TaskMetaDto[];
  ledger?: LedgerEntryDto[];
  remoteStatus?: StatusTaskDto[];
  remoteError?: Error | null;
  runs?: TaskRunDto[];
  runningKey: string | null;
  reconciling: boolean;
  onRunAll: (force: boolean) => void;
  onRunSingle: (taskKey: string) => void;
  onReconcile: () => void;
  onToggleTasks: (uin: string, enabled: boolean) => void;
  onPresence: (uin: string, action: 'online' | 'offline' | 'auto') => void;
  allowlist?: TaskAllowlistDto;
  onToggleAllow?: (taskKey: string, enabled: boolean, nextAllowed: string[]) => void;
  onRelogin: (uin: string) => void;
  onDelete: (uin: string) => void;
  onRefreshRemote?: () => void;
  onPetDirtyChange: (dirty: boolean) => void;
  onOpenMobileSidebar: () => void;
}

function formatTime(value?: number) {
  if (!value) return '—';
  return new Date(value).toLocaleString('zh-CN', {
    month: 'numeric',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

function taskStateBadge(state?: string): { label: string; tone: BadgeTone } {
  switch (state) {
    case 'DONE':
      return { label: '已完成', tone: 'success' };
    case 'PENDING':
      return { label: '待对账', tone: 'warning' };
    case 'FAILED':
      return { label: '失败', tone: 'danger' };
    case 'SKIPPED':
      return { label: '已跳过', tone: 'neutral' };
    default:
      return { label: '未运行', tone: 'neutral' };
  }
}

export function AccountDetail({
  account,
  tab,
  onTabChange,
  tasks,
  ledger: propLedger,
  remoteStatus: propRemoteStatus,
  remoteError: propRemoteError,
  runs: propRuns,
  runningKey,
  reconciling,
  onRunAll,
  onRunSingle,
  onReconcile,
  onToggleTasks,
  onPresence,
  allowlist: propAllowlist,
  onToggleAllow,
  onRelogin,
  onDelete,
  onRefreshRemote,
  onPetDirtyChange,
  onOpenMobileSidebar,
}: AccountDetailProps) {
  const queryClient = useQueryClient();
  const [remoteExpanded, setRemoteExpanded] = useState(false);

  const ledgerQuery = useQuery({
    queryKey: queryKeys.ledger(account.uin),
    queryFn: () => api.ledger(account.uin),
    enabled: propLedger === undefined && tab === 'tasks',
    refetchInterval: 12000,
    refetchIntervalInBackground: false,
  });
  const remoteStatusQuery = useQuery({
    queryKey: queryKeys.remoteStatus(account.uin),
    queryFn: () => api.remoteStatus(account.uin),
    enabled: propRemoteStatus === undefined && Boolean(account.online && tab === 'tasks'),
    retry: false,
  });
  const allowlistQuery = useQuery({
    queryKey: queryKeys.allowlist(account.uin),
    queryFn: () => api.taskAllowlist(account.uin),
    enabled: propAllowlist === undefined && tab === 'tasks',
  });
  const runsQuery = useQuery({
    queryKey: queryKeys.runs(account.uin),
    queryFn: () => api.runs(account.uin, 40),
    enabled: propRuns === undefined && tab === 'activity',
    refetchInterval: 12000,
    refetchIntervalInBackground: false,
  });

  const ledger = propLedger ?? ledgerQuery.data ?? [];
  const remoteStatus = propRemoteStatus ?? remoteStatusQuery.data;
  const remoteError = propRemoteError !== undefined
    ? propRemoteError
    : (remoteStatusQuery.error instanceof Error ? remoteStatusQuery.error : null);
  const allowlist = propAllowlist ?? allowlistQuery.data;
  const runs = propRuns ?? runsQuery.data ?? [];
  const handleRefreshRemote = onRefreshRemote ?? (() => { void remoteStatusQuery.refetch(); });
  const handleToggleAllow = (taskKey: string, next: boolean) => {
    const current = new Set(allowlist?.allowed ?? tasks.map((t) => t.key));
    if (next) current.add(taskKey);
    else current.delete(taskKey);
    const nextAllowed = Array.from(current);
    if (onToggleAllow) {
      onToggleAllow(taskKey, next, nextAllowed);
    } else {
      void api.setTaskAllowlist(account.uin, nextAllowed).then(() => {
        void queryClient.invalidateQueries({ queryKey: queryKeys.allowlist(account.uin) });
        void queryClient.invalidateQueries({ queryKey: queryKeys.accounts });
      });
    }
  };

  const ledgerByKey = useMemo(
    () => new Map(ledger.map((entry) => [entry.taskKey, entry])),
    [ledger],
  );
  const allowed = new Set(allowlist?.allowed ?? tasks.map((t) => t.key));
  const displayName =
    account.nickname && account.nickname !== account.uin
      ? account.nickname
      : `QQ ${account.uin}`;
  const presence: 'auto' | 'online' | 'offline' =
    account.presenceMode === 'MANUAL_ONLINE'
      ? 'online'
      : account.presenceMode === 'MANUAL_OFFLINE'
        ? 'offline'
        : 'auto';
  const progressPct = account.totalCount
    ? Math.min(100, Math.round((account.doneCount / account.totalCount) * 100))
    : 0;
  const remoteDoneCount = (remoteStatus ?? []).filter((item) => item.done).length;

  return (
    <section className="ui-scroll min-w-0 flex-1 overflow-y-auto">
      {/* Sticky Apple Toolbar */}
      <header className="ui-vibrancy sticky top-0 z-20 border-b border-[var(--line-subtle)]">
        <div className="mx-auto max-w-5xl px-5 py-3.5 sm:px-8">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex min-w-0 items-center gap-3">
              <Button
                variant="secondary"
                size="icon"
                onClick={onOpenMobileSidebar}
                aria-label="打开导航"
                className="md:hidden"
              >
                <Menu className="h-4 w-4" />
              </Button>
              <QqAvatar uin={account.uin} nickname={account.nickname} size={40} />
              <div className="min-w-0">
                <div className="flex flex-wrap items-center gap-2">
                  <h1 className="truncate text-[18px] font-semibold tracking-tight text-[var(--label-primary)]">
                    {displayName}
                  </h1>
                  <Badge tone={account.online ? 'success' : 'neutral'} dot>
                    {account.online ? '在线' : '离线'}
                  </Badge>
                  {account.riskRestricted && (
                    <Badge tone="warning" icon={<ShieldAlert className="h-3 w-3" />}>
                      受限
                    </Badge>
                  )}
                </div>
                <p className="mt-0.5 text-[12px] text-[var(--label-secondary)]">
                  QQ {account.uin}{account.qqVersion ? ` · v${account.qqVersion}` : ''} · {account.dailyWindow || '等待排定运行窗口'}
                </p>
              </div>
            </div>

            <div className="flex items-center gap-2">
              {account.verifyReason && (
                <Button
                  variant="secondary"
                  size="sm"
                  icon={<UserRoundCheck className="h-3.5 w-3.5" />}
                  onClick={() => onRelogin(account.uin)}
                >
                  重新登录
                </Button>
              )}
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
              <DropdownMenu
                ariaLabel="更多账号操作"
                trigger={<MoreHorizontal className="h-4 w-4" />}
                items={[
                  {
                    key: 'presence-auto',
                    label: '在线模式：自动窗口',
                    icon: <Wifi className="h-3.5 w-3.5" />,
                    active: presence === 'auto',
                    onSelect: () => onPresence(account.uin, 'auto'),
                  },
                  {
                    key: 'presence-online',
                    label: '在线模式：保持在线',
                    icon: <Wifi className="h-3.5 w-3.5" />,
                    active: presence === 'online',
                    onSelect: () => onPresence(account.uin, 'online'),
                  },
                  {
                    key: 'presence-offline',
                    label: '在线模式：手动下线',
                    icon: <WifiOff className="h-3.5 w-3.5" />,
                    active: presence === 'offline',
                    onSelect: () => onPresence(account.uin, 'offline'),
                  },
                  {
                    key: 'relogin',
                    label: '重新登录 / 更新凭证',
                    icon: <UserRoundCheck className="h-3.5 w-3.5" />,
                    dividerBefore: true,
                    onSelect: () => onRelogin(account.uin),
                  },
                  {
                    key: 'force-run',
                    label: '强制重跑今日全部任务',
                    icon: <RefreshCw className="h-3.5 w-3.5" />,
                    disabled: runningKey !== null,
                    onSelect: () => onRunAll(true),
                  },
                  {
                    key: 'delete',
                    label: '移除此账号',
                    icon: <Trash2 className="h-3.5 w-3.5" />,
                    danger: true,
                    dividerBefore: true,
                    onSelect: () => onDelete(account.uin),
                  },
                ]}
              />
            </div>
          </div>

          <div className="mt-3.5 flex flex-wrap items-center justify-between gap-3">
            <SegmentedControl
              value={tab}
              onChange={onTabChange}
              options={[
                { value: 'tasks', label: '每日任务', icon: <Check className="h-3.5 w-3.5" /> },
                { value: 'activity', label: '执行记录', icon: <Activity className="h-3.5 w-3.5" /> },
                { value: 'pet', label: '宠物托管', icon: <PawPrint className="h-3.5 w-3.5" /> },
              ]}
            />
            <Switch
              checked={account.tasksEnabled}
              onChange={(enabled) => onToggleTasks(account.uin, enabled)}
              label={account.tasksEnabled ? '每日任务已开启' : '每日任务已暂停'}
            />
          </div>
        </div>
      </header>

      <main className="mx-auto max-w-5xl space-y-6 px-5 py-6 sm:px-8">
        {tab === 'tasks' && (
          <>
            {/* Compact Progress Summary */}
            <section className="ui-surface p-5">
              <div className="flex flex-wrap items-end justify-between gap-4">
                <div>
                  <p className="text-[12px] font-medium text-[var(--label-secondary)]">
                    今日任务进度
                  </p>
                  <div className="tabular-nums mt-1 flex items-baseline gap-2">
                    <span className="text-[28px] font-semibold tracking-tight text-[var(--label-primary)]">
                      {account.doneCount}
                    </span>
                    <span className="text-[14px] text-[var(--label-secondary)]">
                      / {account.totalCount} 已完成
                    </span>
                  </div>
                  <p className="mt-1 text-[12px] text-[var(--label-secondary)]">
                    {account.pendingCount} 项待对账 · {account.failedCount} 项失败
                    {runs[0] ? ` · 最近执行 ${formatTime(runs[0].createdAt)}` : ''}
                  </p>
                </div>

                <div className="w-full max-w-[260px]">
                  <div className="mb-1.5 flex items-center justify-between text-[12px]">
                    <span className="text-[var(--label-secondary)]">完成率</span>
                    <span className="tabular-nums font-semibold text-[var(--label-primary)]">
                      {progressPct}%
                    </span>
                  </div>
                  <div className="ui-progress">
                    <i style={{ width: `${progressPct}%` }} />
                  </div>
                </div>
              </div>
            </section>

            {/* Daily Tasks Grouped List */}
            <GroupedList
              title="自动任务列表"
              subtitle="开启开关纳入每日自动执行，点击右侧按钮可单次触发"
            >
              {tasks.length === 0 ? (
                <div className="px-5 py-10 text-center text-[13px] text-[var(--label-tertiary)]">
                  暂无可运行任务
                </div>
              ) : (
                tasks.map((task) => {
                  const entry = ledgerByKey.get(task.key);
                  const enabled = allowed.has(task.key);
                  const badge = taskStateBadge(entry?.state);
                  return (
                    <div
                      key={task.key}
                      className="flex items-center gap-3.5 px-4 py-3.5 transition-colors hover:bg-[var(--bg-hover)] sm:px-5"
                    >
                      <div className="grid h-8 w-8 shrink-0 place-items-center rounded-[10px] bg-[var(--tint-blue-soft)] text-[var(--tint-blue)]">
                        <Sparkles className="h-4 w-4" />
                      </div>
                      <div className="min-w-0 flex-1">
                        <div className="flex flex-wrap items-center gap-2">
                          <span className="truncate text-[14px] font-medium text-[var(--label-primary)]">
                            {task.title}
                          </span>
                          <Badge tone={badge.tone} dot>
                            {badge.label}
                          </Badge>
                        </div>
                        <p className="mt-0.5 truncate text-[12px] text-[var(--label-secondary)]">
                          {task.category}
                          {entry?.detail ? ` · ${entry.detail}` : ''}
                        </p>
                      </div>
                      <Switch
                        checked={enabled}
                        onChange={(next) => handleToggleAllow(task.key, next)}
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
                      if (!remoteExpanded) handleRefreshRemote();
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
                      <Badge tone={item.done ? 'success' : 'neutral'} dot>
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
                <div className="flex items-center gap-2.5 px-4 py-3 text-[12px] text-[var(--label-secondary)] sm:px-5">
                  <Cloud className="h-4 w-4 shrink-0 text-[var(--tint-blue)]" />
                  <span>
                    本地账本已自动与远端 0x9172 关联，需要核对每项原始状态时点击右侧「查看远端明细」。
                  </span>
                </div>
              )}
            </GroupedList>
          </>
        )}

        {tab === 'activity' && (
          <GroupedList title="执行记录" subtitle={`最近 ${runs.length} 次任务运行记录`}>
            {runs.length > 0 ? (
              runs.map((run) => (
                <div
                  key={run.id}
                  className="flex items-start gap-3.5 px-4 py-3.5 sm:px-5"
                >
                  <div
                    className="mt-0.5 grid h-8 w-8 shrink-0 place-items-center rounded-full"
                    style={{
                      backgroundColor: run.ok
                        ? 'var(--tint-green-soft)'
                        : run.pending
                          ? 'var(--tint-orange-soft)'
                          : 'var(--tint-red-soft)',
                      color: run.ok
                        ? 'var(--tint-green-text)'
                        : run.pending
                          ? 'var(--tint-orange-text)'
                          : 'var(--tint-red-text)',
                    }}
                  >
                    <Activity className="h-4 w-4" />
                  </div>
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <span className="text-[14px] font-medium text-[var(--label-primary)]">
                        {run.taskKey}
                      </span>
                      <time className="tabular-nums text-[12px] text-[var(--label-tertiary)]">
                        {formatTime(run.createdAt)}
                      </time>
                    </div>
                    <p className="mt-0.5 text-[12px] leading-5 text-[var(--label-secondary)]">
                      {run.detail || '无附加信息'} · {(run.durationMs / 1000).toFixed(1)} 秒
                    </p>
                  </div>
                </div>
              ))
            ) : (
              <p className="px-5 py-10 text-center text-[13px] text-[var(--label-tertiary)]">
                还没有执行记录
              </p>
            )}
          </GroupedList>
        )}

        {tab === 'pet' && (
          <Suspense
            fallback={
              <div className="ui-surface flex min-h-[220px] items-center justify-center text-[13px] text-[var(--label-secondary)]">
                正在加载宠物模块…
              </div>
            }
          >
            <PetPanel uin={account.uin} onDirtyChange={onPetDirtyChange} />
          </Suspense>
        )}
      </main>
    </section>
  );
}
