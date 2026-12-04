import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import {
  AlertTriangle,
  ArrowUpRight,
  Check,
  CheckCircle2,
  Clock3,
  Copy,
  Moon,
  Play,
  Plus,
  Server,
  Sparkles,
  Sun,
  Users,
} from 'lucide-react';
import { api, type AccountDto, type HealthDto, type SchedulerDto, type SignHealthDto } from '../api';
import type { AccountTabKey } from '../hooks/useAppNavigation';
import { queryKeys } from '../lib/queryKeys';
import { QqAvatar } from './QqAvatar';
import { Badge } from './ui/Badge';
import { Button } from './ui/Button';
import { GroupedList } from './ui/GroupedList';
import { PageLayout } from './ui/PageLayout';
import { SegmentedControl } from './ui/SegmentedControl';
import { Sheet } from './ui/Sheet';

interface GlobalOverviewProps {
  accounts: AccountDto[];
  health?: HealthDto;
  signHealth?: SignHealthDto;
  scheduler?: SchedulerDto;
  logs?: string[];
  theme: 'light' | 'dark';
  onToggleTheme: () => void;
  onOpenServerConfig?: () => void;
  onSaveSchedule: (start: string, end: string) => Promise<void>;
  onSelectAccount: (uin: string, tab?: AccountTabKey) => void;
  onRelogin: (uin: string) => void;
  onRunAccount: (uin: string) => Promise<void>;
  onAddAccount: () => void;
}

function logTone(line: string) {
  if (/error|fail|exception|失败/i.test(line)) return 'text-[var(--tint-red-text)]';
  if (/warn|风控|熔断/i.test(line)) return 'text-[var(--tint-orange-text)]';
  if (/done|完成|成功/i.test(line)) return 'text-[var(--tint-green-text)]';
  return 'text-[var(--label-secondary)]';
}

function logDotColor(line: string) {
  if (/error|fail|exception|失败/i.test(line)) return 'var(--tint-red)';
  if (/warn|风控|熔断/i.test(line)) return 'var(--tint-orange)';
  if (/done|完成|成功/i.test(line)) return 'var(--tint-green)';
  return 'var(--label-tertiary)';
}

function isIssueLog(line: string) {
  return /error|fail|exception|失败|warn|风控|熔断/i.test(line);
}

export function GlobalOverview({
  accounts,
  health,
  signHealth,
  scheduler,
  logs: propLogs,
  theme,
  onToggleTheme,
  onOpenServerConfig,
  onSaveSchedule,
  onSelectAccount,
  onRelogin,
  onRunAccount,
  onAddAccount,
}: GlobalOverviewProps) {
  const [running, setRunning] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  const [logFilter, setLogFilter] = useState<'all' | 'issues'>('all');
  const logsQuery = useQuery({
    queryKey: queryKeys.logs,
    queryFn: () => api.logs(150),
    enabled: propLogs === undefined,
    refetchInterval: 10000,
    refetchIntervalInBackground: false,
  });
  const logs = propLogs ?? logsQuery.data ?? [];
  const [scheduleSheetOpen, setScheduleSheetOpen] = useState(false);
  const [start, setStart] = useState(scheduler?.windowStart ?? '09:00');
  const [end, setEnd] = useState(scheduler?.windowEnd ?? '11:00');
  const [savingSchedule, setSavingSchedule] = useState(false);

  useEffect(() => {
    if (!scheduler) return;
    setStart(scheduler.windowStart);
    setEnd(scheduler.windowEnd);
  }, [scheduler?.windowStart, scheduler?.windowEnd]);

  const online = accounts.filter((a) => a.online).length;
  const needsAttention = accounts.filter((a) => a.verifyReason || a.riskRestricted);
  const done = accounts.reduce((sum, a) => sum + a.doneCount, 0);
  const total = accounts.reduce((sum, a) => sum + a.totalCount, 0);
  const totalPct = total > 0 ? Math.min(100, Math.round((done / total) * 100)) : 0;
  const signOk = Boolean(signHealth?.configured && signHealth?.healthy);
  const serviceHealthy = Boolean(health?.ok && signOk);

  const issueLogCount = useMemo(() => logs.filter(isIssueLog).length, [logs]);
  const visibleLogs = useMemo(() => {
    const reversed = [...logs].reverse();
    const filtered = logFilter === 'issues' ? reversed.filter(isIssueLog) : reversed;
    return filtered.slice(0, 14);
  }, [logs, logFilter]);

  const runOne = async (uin: string) => {
    setRunning(uin);
    try {
      await onRunAccount(uin);
    } finally {
      setRunning(null);
    }
  };

  return (
    <>
      <PageLayout
        headerClassName="flex flex-wrap items-center justify-between gap-3"
        header={
          <>
            <div className="flex min-w-0 items-center gap-3">
              <div
                className="grid h-9 w-9 shrink-0 place-items-center rounded-[11px] text-white shadow-sm"
                style={{
                  background:
                    'linear-gradient(145deg, var(--tint-blue) 0%, color-mix(in srgb, var(--tint-blue) 78%, var(--tint-teal)) 100%)',
                }}
              >
                <Sparkles className="h-4 w-4" />
              </div>
              <div className="min-w-0">
                <h1 className="truncate text-[19px] font-semibold tracking-tight text-[var(--label-primary)]">
                  AutoSinin
                </h1>
                <p className="truncate text-[12px] text-[var(--label-secondary)]">
                  {health?.day ?? '今天'}
                  {health?.transportType ? ` · ${health.transportType}` : ''}
                </p>
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              {serviceHealthy ? (
                <Badge tone="neutral" dot>
                  服务与 QSign 正常
                </Badge>
              ) : (
                <>
                  {!health?.ok && (
                    <Badge tone="warning" dot>
                      服务异常
                    </Badge>
                  )}
                  {!signOk && (
                    <Badge tone="warning" dot>
                      QSign 异常
                    </Badge>
                  )}
                </>
              )}
              {onOpenServerConfig && (
                <button
                  type="button"
                  onClick={onOpenServerConfig}
                  aria-label="连接服务器设置"
                  title="连接服务器设置"
                  className="ui-glass-pill inline-flex h-[34px] w-[34px] items-center justify-center text-[var(--label-secondary)] hover:text-[var(--label-primary)]"
                >
                  <Server className="h-4 w-4" />
                </button>
              )}
              <button
                type="button"
                onClick={onToggleTheme}
                aria-label={theme === 'light' ? '切换深色模式' : '切换浅色模式'}
                title={theme === 'light' ? '切换深色模式' : '切换浅色模式'}
                className="ui-glass-pill inline-flex h-[34px] w-[34px] items-center justify-center text-[var(--label-secondary)] hover:text-[var(--label-primary)]"
              >
                {theme === 'light' ? <Moon className="h-4 w-4" /> : <Sun className="h-4 w-4" />}
              </button>
              <Button
                variant="primary"
                size="sm"
                icon={<Plus className="h-3.5 w-3.5" />}
                onClick={onAddAccount}
              >
                添加账号
              </Button>
            </div>
          </>
        }
      >
        {/* Urgent Attention Banner */}
        {needsAttention.length > 0 && (
          <section className="rounded-[14px] border border-[var(--tint-orange)]/30 bg-[var(--tint-orange-soft)] px-4 py-3.5">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex items-center gap-2.5">
                <span className="ui-icon-badge h-8 w-8 bg-[var(--tint-orange)]/15 text-[var(--tint-orange-text)]">
                  <AlertTriangle className="h-4 w-4" />
                </span>
                <div>
                  <p className="text-[13px] font-semibold text-[var(--label-primary)]">
                    有 {needsAttention.length} 个账号需要重新登录或解除风控
                  </p>
                  <p className="text-[12px] text-[var(--label-secondary)]">
                    点击下方账号快速恢复在线状态
                  </p>
                </div>
              </div>
              <div className="flex flex-wrap gap-2">
                {needsAttention.map((account) => (
                  <button
                    key={account.uin}
                    type="button"
                    onClick={() =>
                      account.verifyReason ? onRelogin(account.uin) : onSelectAccount(account.uin)
                    }
                    className="inline-flex min-h-[34px] items-center gap-2 rounded-full border border-[var(--line-subtle)] bg-[var(--bg-surface)] py-1 pr-2.5 pl-1.5 text-[12px] font-medium text-[var(--label-primary)] transition-colors hover:bg-[var(--bg-hover)]"
                  >
                    <QqAvatar uin={account.uin} nickname={account.nickname} size={20} />
                    <span>{account.nickname || account.uin}</span>
                    <span className="font-semibold text-[var(--tint-orange-text)]">
                      {account.verifyReason ? '重新登录' : '查看'}
                    </span>
                    <ArrowUpRight className="h-3 w-3 text-[var(--label-tertiary)]" />
                  </button>
                ))}
              </div>
            </div>
          </section>
        )}

        {/* Compact 4-Metric Strip with Icons & Total Progress Bar */}
        <section className="grid grid-cols-2 gap-3 md:grid-cols-4" aria-label="核心运行指标">
          <div className="ui-surface flex flex-col justify-between p-4">
            <div className="flex items-center justify-between">
              <span className="text-[12px] font-medium text-[var(--label-secondary)]">在线账号</span>
              <span className="ui-icon-badge h-7 w-7 bg-[var(--bg-sunken)] text-[var(--label-secondary)]">
                <Users className="h-3.5 w-3.5" />
              </span>
            </div>
            <div className="mt-3">
              <p className="tabular-nums text-[24px] font-semibold leading-none tracking-tight text-[var(--label-primary)]">
                {online}
                <span className="ml-1 text-[13px] font-normal text-[var(--label-tertiary)]">
                  / {accounts.length}
                </span>
              </p>
              <p className="mt-1.5 text-[12px] text-[var(--label-tertiary)]">
                {accounts.length > 0 && online === accounts.length ? '全部已在线' : '自动维护连接'}
              </p>
            </div>
          </div>

          <div className="ui-surface flex flex-col justify-between p-4">
            <div className="flex items-center justify-between">
              <span className="text-[12px] font-medium text-[var(--label-secondary)]">今日完成</span>
              <span className="ui-icon-badge h-7 w-7 bg-[var(--tint-blue-soft)] text-[var(--tint-blue)]">
                <CheckCircle2 className="h-3.5 w-3.5" />
              </span>
            </div>
            <div className="mt-3">
              <div className="flex items-baseline justify-between gap-2">
                <p className="tabular-nums text-[24px] font-semibold leading-none tracking-tight text-[var(--label-primary)]">
                  {done}
                  <span className="ml-1 text-[13px] font-normal text-[var(--label-tertiary)]">
                    / {total}
                  </span>
                </p>
                <span className="tabular-nums text-[12px] font-semibold text-[var(--tint-blue)]">
                  {totalPct}%
                </span>
              </div>
              <div className="ui-progress mt-2">
                <i style={{ width: `${totalPct}%` }} />
              </div>
            </div>
          </div>

          <div className="ui-surface flex flex-col justify-between p-4">
            <div className="flex items-center justify-between">
              <span className="text-[12px] font-medium text-[var(--label-secondary)]">待处理</span>
              <span
                className={`ui-icon-badge h-7 w-7 ${
                  needsAttention.length
                    ? 'bg-[var(--tint-orange-soft)] text-[var(--tint-orange-text)]'
                    : 'bg-[var(--bg-sunken)] text-[var(--label-tertiary)]'
                }`}
              >
                <AlertTriangle className="h-3.5 w-3.5" />
              </span>
            </div>
            <div className="mt-3">
              <p
                className="tabular-nums text-[24px] font-semibold leading-none tracking-tight"
                style={{
                  color: needsAttention.length
                    ? 'var(--tint-orange-text)'
                    : 'var(--label-primary)',
                }}
              >
                {needsAttention.length}
                <span className="ml-1 text-[13px] font-normal text-[var(--label-tertiary)]">
                  个
                </span>
              </p>
              <p className="mt-1.5 text-[12px] text-[var(--label-tertiary)]">
                {needsAttention.length > 0 ? '需人工重新登录' : '全部运行平稳'}
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={() => setScheduleSheetOpen(true)}
            className="ui-surface flex flex-col justify-between p-4 text-left transition-colors hover:border-[var(--line-strong)]"
          >
            <div className="flex items-center justify-between">
              <span className="text-[12px] font-medium text-[var(--label-secondary)]">
                自动运行窗口
              </span>
              <span className="ui-icon-badge h-7 w-7 bg-[var(--bg-sunken)] text-[var(--label-secondary)]">
                <Clock3 className="h-3.5 w-3.5" />
              </span>
            </div>
            <div className="mt-3">
              <p className="tabular-nums text-[20px] font-semibold leading-none tracking-tight text-[var(--label-primary)]">
                {scheduler ? `${scheduler.windowStart}–${scheduler.windowEnd}` : '—'}
              </p>
              <p
                className="mt-1.5 truncate text-[12px] text-[var(--label-tertiary)]"
                title={scheduler?.lastSummary || undefined}
              >
                {scheduler?.nextRunAt
                  ? `下次 ${new Date(scheduler.nextRunAt).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })}`
                  : scheduler?.lastSummary || '点击调整窗口'}
              </p>
            </div>
          </button>
        </section>

        {/* Compact Accounts List (Preserved) */}
        <GroupedList
          title="托管账号"
          subtitle="点击账号进入任务与宠物托管面板"
          trailing={
            <span className="text-[12px] text-[var(--label-tertiary)]">自动刷新</span>
          }
        >
          {accounts.length === 0 ? (
            <div className="flex flex-col items-center justify-center px-6 py-12 text-center">
              <Users className="h-7 w-7 text-[var(--label-tertiary)]" />
              <p className="mt-3 text-[14px] font-medium text-[var(--label-primary)]">
                还没有托管账号
              </p>
              <p className="mt-1 text-[12px] text-[var(--label-secondary)]">
                添加一个 QQ 账号后即可开始自动执行每日任务。
              </p>
              <Button
                variant="primary"
                size="sm"
                icon={<Plus className="h-3.5 w-3.5" />}
                onClick={onAddAccount}
                className="mt-4"
              >
                添加账号
              </Button>
            </div>
          ) : (
            accounts.map((account) => {
              const percent = account.totalCount
                ? Math.round((account.doneCount / account.totalCount) * 100)
                : 0;
              const name =
                account.nickname && account.nickname !== account.uin
                  ? account.nickname
                  : `QQ ${account.uin}`;
              return (
                <div
                  key={account.uin}
                  className="flex items-center gap-4 px-4 py-3.5 transition-colors hover:bg-[var(--bg-hover)] sm:px-5"
                >
                  <button
                    type="button"
                    onClick={() => onSelectAccount(account.uin, 'tasks')}
                    className="flex min-w-0 flex-1 items-center gap-3 text-left"
                  >
                    <QqAvatar uin={account.uin} nickname={account.nickname} size={38} />
                    <span className="min-w-0 flex-1">
                      <span className="flex flex-wrap items-center gap-2">
                        <span className="truncate text-[14px] font-medium text-[var(--label-primary)]">
                          {name}
                        </span>
                        <Badge
                          tone={
                            account.verifyReason
                              ? 'warning'
                              : account.online
                                ? 'success'
                                : 'neutral'
                          }
                          dot
                        >
                          {account.verifyReason ? '需登录' : account.online ? '在线' : '离线'}
                        </Badge>
                      </span>
                      <span className="mt-0.5 block truncate text-[12px] text-[var(--label-secondary)]">
                        QQ {account.uin}
                        {account.dailyWindow ? ` · ${account.dailyWindow}` : ''}
                      </span>
                    </span>
                  </button>

                  <div className="hidden w-40 sm:block">
                    <div className="mb-1 flex justify-between text-[12px] text-[var(--label-secondary)]">
                      <span>进度</span>
                      <span className="tabular-nums font-medium text-[var(--label-primary)]">
                        {account.doneCount}/{account.totalCount}
                      </span>
                    </div>
                    <div className="ui-progress">
                      <i style={{ width: `${percent}%` }} />
                    </div>
                  </div>

                  <Button
                    variant="secondary"
                    size="sm"
                    loading={running === account.uin}
                    disabled={running !== null}
                    icon={<Play className="h-3 w-3 fill-current" />}
                    onClick={() => void runOne(account.uin)}
                  >
                    运行
                  </Button>
                </div>
              );
            })
          )}
        </GroupedList>

        {/* Recent Logs with Status Dots & Issue Count Filter */}
        <GroupedList
          title="系统日志"
          subtitle="最新服务与调度输出"
          trailing={
            <div className="flex items-center gap-2">
              <SegmentedControl
                value={logFilter}
                onChange={setLogFilter}
                options={[
                  { value: 'all', label: '全部' },
                  {
                    value: 'issues',
                    label: '仅异常',
                    badge: issueLogCount > 0 ? issueLogCount : undefined,
                  },
                ]}
              />
              <Button
                variant="ghost"
                size="sm"
                icon={copied ? <Check className="h-3.5 w-3.5" /> : <Copy className="h-3.5 w-3.5" />}
                onClick={async () => {
                  try {
                    await navigator.clipboard.writeText(logs.slice(-40).join('\n'));
                    setCopied(true);
                    setTimeout(() => setCopied(false), 1800);
                  } catch {
                    // ignore
                  }
                }}
              >
                {copied ? '已复制' : '复制'}
              </Button>
            </div>
          }
        >
          {visibleLogs.length > 0 ? (
            visibleLogs.map((line, index) => (
              <div
                key={`${index}-${line.slice(0, 24)}`}
                className="flex items-start gap-2.5 px-4 py-2.5 sm:px-5"
              >
                <span
                  className="mt-1.5 h-1.5 w-1.5 shrink-0 rounded-full"
                  style={{ backgroundColor: logDotColor(line) }}
                />
                <p className={`min-w-0 flex-1 break-all font-mono text-[12px] leading-5 ${logTone(line)}`}>
                  {line}
                </p>
              </div>
            ))
          ) : (
            <p className="px-5 py-6 text-center text-[13px] text-[var(--label-tertiary)]">
              {logFilter === 'issues' ? '近期没有异常日志' : '暂无日志输出'}
            </p>
          )}
        </GroupedList>
      </PageLayout>

      {/* Schedule Window Modal */}
      <Sheet
        open={scheduleSheetOpen}
        variant="modal"
        title="自动运行窗口"
        subtitle="系统将在每日设定时间段内随机调度各账号任务"
        onClose={() => setScheduleSheetOpen(false)}
      >
        <form
          className="space-y-4 p-5"
          onSubmit={async (e) => {
            e.preventDefault();
            setSavingSchedule(true);
            try {
              await onSaveSchedule(start, end);
              setScheduleSheetOpen(false);
            } finally {
              setSavingSchedule(false);
            }
          }}
        >
          <div className="grid grid-cols-2 gap-3">
            <label className="text-[12px] font-medium text-[var(--label-secondary)]">
              开始时间
              <input
                type="time"
                value={start}
                onChange={(e) => setStart(e.target.value)}
                className="ui-input mt-1.5"
              />
            </label>
            <label className="text-[12px] font-medium text-[var(--label-secondary)]">
              结束时间
              <input
                type="time"
                value={end}
                onChange={(e) => setEnd(e.target.value)}
                className="ui-input mt-1.5"
              />
            </label>
          </div>
          <div className="flex justify-end gap-2 pt-2">
            <Button variant="secondary" size="md" onClick={() => setScheduleSheetOpen(false)}>
              取消
            </Button>
            <Button type="submit" variant="primary" size="md" loading={savingSchedule}>
              保存窗口
            </Button>
          </div>
        </form>
      </Sheet>
    </>
  );
}
