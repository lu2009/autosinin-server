import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { api } from '../api';
import {
  AlertTriangle,
  ArrowUpRight,
  Check,
  Clock3,
  Copy,
  Menu,
  Play,
  Plus,
  Users,
} from 'lucide-react';
import { AccountDto, HealthDto, SchedulerDto, SignHealthDto } from '../api';
import { queryKeys } from '../lib/queryKeys';
import { QqAvatar } from './QqAvatar';
import { Badge } from './ui/Badge';
import { Button } from './ui/Button';
import { GroupedList } from './ui/GroupedList';
import { SegmentedControl } from './ui/SegmentedControl';
import { Sheet } from './ui/Sheet';

interface GlobalOverviewProps {
  accounts: AccountDto[];
  health?: HealthDto;
  signHealth?: SignHealthDto;
  scheduler?: SchedulerDto;
  logs?: string[];
  onSaveSchedule: (start: string, end: string) => Promise<void>;
  onSelectAccount: (uin: string) => void;
  onRelogin: (uin: string) => void;
  onRunAccount: (uin: string) => Promise<void>;
  onAddAccount: () => void;
  onOpenMobileSidebar: () => void;
}

function logTone(line: string) {
  if (/error|fail|exception|失败/i.test(line)) return 'text-[var(--tint-red-text)]';
  if (/warn|风控|熔断/i.test(line)) return 'text-[var(--tint-orange-text)]';
  if (/done|完成|成功/i.test(line)) return 'text-[var(--tint-green-text)]';
  return 'text-[var(--label-secondary)]';
}

function isIssueLog(line: string) {
  return /error|fail|exception|失败|warn|风控|熔断/i.test(line);
}

export function GlobalOverview({
  accounts,
  health,
  scheduler,
  logs: propLogs,
  onSaveSchedule,
  onSelectAccount,
  onRelogin,
  onRunAccount,
  onAddAccount,
  onOpenMobileSidebar,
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

  const visibleLogs = useMemo(() => {
    const reversed = [...logs].reverse();
    const filtered = logFilter === 'issues' ? reversed.filter(isIssueLog) : reversed;
    return filtered.slice(0, 12);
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
    <section className="ui-scroll min-w-0 flex-1 overflow-y-auto">
      {/* Sticky Minimal Toolbar */}
      <header className="ui-vibrancy sticky top-0 z-10 border-b border-[var(--line-subtle)]">
        <div className="mx-auto flex max-w-5xl items-center justify-between gap-3 px-5 py-3.5 sm:px-8">
          <div className="flex items-center gap-3">
            <Button
              variant="secondary"
              size="icon"
              onClick={onOpenMobileSidebar}
              aria-label="打开导航"
              className="md:hidden"
            >
              <Menu className="h-4 w-4" />
            </Button>
            <div>
              <h1 className="text-[19px] font-semibold tracking-tight text-[var(--label-primary)]">
                运行概览
              </h1>
              <p className="text-[12px] text-[var(--label-secondary)]">
                {health?.day ?? '今天'}
                {health?.transportType ? ` · ${health.transportType}` : ''}
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2">
            <Badge tone={health?.ok ? 'success' : 'warning'} dot>
              {health?.ok ? '服务正常' : '检查服务'}
            </Badge>
            <Button
              variant="primary"
              size="sm"
              icon={<Plus className="h-3.5 w-3.5" />}
              onClick={onAddAccount}
            >
              添加账号
            </Button>
          </div>
        </div>
      </header>

      <main className="mx-auto max-w-5xl space-y-6 px-5 py-6 sm:px-8">
        {/* Urgent Attention Banner (First on screen when needed) */}
        {needsAttention.length > 0 && (
          <section className="rounded-[14px] border border-[var(--tint-orange)]/30 bg-[var(--tint-orange-soft)] px-4 py-3.5">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex items-center gap-2.5">
                <AlertTriangle className="h-4 w-4 shrink-0 text-[var(--tint-orange-text)]" />
                <span className="text-[13px] font-semibold text-[var(--label-primary)]">
                  有 {needsAttention.length} 个账号需要重新登录或解除风控
                </span>
              </div>
              <div className="flex flex-wrap gap-2">
                {needsAttention.map((account) => (
                  <button
                    key={account.uin}
                    type="button"
                    onClick={() =>
                      account.verifyReason ? onRelogin(account.uin) : onSelectAccount(account.uin)
                    }
                    className="inline-flex items-center gap-2 rounded-full border border-[var(--line-subtle)] bg-[var(--bg-surface)] py-1 pr-2.5 pl-1.5 text-[12px] font-medium text-[var(--label-primary)] transition-colors hover:bg-[var(--bg-hover)]"
                  >
                    <QqAvatar uin={account.uin} nickname={account.nickname} size={20} />
                    <span>{account.nickname || account.uin}</span>
                    <span className="text-[var(--tint-orange-text)]">
                      {account.verifyReason ? '重新登录' : '查看'}
                    </span>
                    <ArrowUpRight className="h-3 w-3 text-[var(--label-tertiary)]" />
                  </button>
                ))}
              </div>
            </div>
          </section>
        )}

        {/* Compact 4-Metric Strip */}
        <section className="grid grid-cols-2 gap-3 lg:grid-cols-4" aria-label="核心运行指标">
          <div className="ui-surface p-4">
            <p className="text-[12px] font-medium text-[var(--label-secondary)]">在线账号</p>
            <p className="tabular-nums mt-1.5 text-[24px] font-semibold tracking-tight text-[var(--label-primary)]">
              {online}
              <span className="ml-1 text-[13px] font-normal text-[var(--label-tertiary)]">
                / {accounts.length}
              </span>
            </p>
          </div>

          <div className="ui-surface p-4">
            <p className="text-[12px] font-medium text-[var(--label-secondary)]">今日完成</p>
            <p className="tabular-nums mt-1.5 text-[24px] font-semibold tracking-tight text-[var(--label-primary)]">
              {done}
              <span className="ml-1 text-[13px] font-normal text-[var(--label-tertiary)]">
                / {total}
              </span>
            </p>
          </div>

          <div className="ui-surface p-4">
            <p className="text-[12px] font-medium text-[var(--label-secondary)]">待处理</p>
            <p
              className="tabular-nums mt-1.5 text-[24px] font-semibold tracking-tight"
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
          </div>

          <button
            type="button"
            onClick={() => setScheduleSheetOpen(true)}
            className="ui-surface p-4 text-left transition-colors hover:border-[var(--line-strong)]"
          >
            <div className="flex items-center justify-between text-[12px] font-medium text-[var(--label-secondary)]">
              <span>自动运行窗口</span>
              <Clock3 className="h-3.5 w-3.5 text-[var(--tint-blue)]" />
            </div>
            <p className="tabular-nums mt-1.5 text-[20px] font-semibold tracking-tight text-[var(--label-primary)]">
              {scheduler ? `${scheduler.windowStart}–${scheduler.windowEnd}` : '—'}
            </p>
            {(scheduler?.nextRunAt || scheduler?.lastSummary) && (
              <p className="mt-1 truncate text-[12px] text-[var(--label-tertiary)]" title={scheduler.lastSummary || undefined}>
                {scheduler.nextRunAt
                  ? `下次 ${new Date(scheduler.nextRunAt).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })}`
                  : scheduler.lastSummary}
              </p>
            )}
          </button>
        </section>

        {/* Accounts List */}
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
                    onClick={() => onSelectAccount(account.uin)}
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

        {/* Recent Logs with Filter */}
        <GroupedList
          title="服务活动"
          subtitle={`显示最新 ${visibleLogs.length} 条记录`}
          trailing={
            <div className="flex items-center gap-2">
              <SegmentedControl
                value={logFilter}
                onChange={setLogFilter}
                options={[
                  { value: 'all', label: '全部' },
                  { value: 'issues', label: '仅异常' },
                ]}
              />
              <Button
                variant="secondary"
                size="icon"
                aria-label="复制当前日志"
                onClick={async () => {
                  try {
                    await navigator.clipboard.writeText(visibleLogs.join('\n'));
                    setCopied(true);
                    window.setTimeout(() => setCopied(false), 1500);
                  } catch {
                    setCopied(false);
                  }
                }}
              >
                {copied ? (
                  <Check className="h-3.5 w-3.5 text-[var(--tint-green-text)]" />
                ) : (
                  <Copy className="h-3.5 w-3.5" />
                )}
              </Button>
            </div>
          }
        >
          {visibleLogs.length > 0 ? (
            visibleLogs.map((line, index) => (
              <p
                key={`${index}-${line.slice(0, 24)}`}
                className={`px-4 py-2.5 font-mono text-[12px] leading-5 sm:px-5 ${logTone(line)}`}
              >
                {line}
              </p>
            ))
          ) : (
            <p className="px-5 py-6 text-center text-[13px] text-[var(--label-tertiary)]">
              {logFilter === 'issues' ? '当前没有异常日志' : '暂无服务日志'}
            </p>
          )}
        </GroupedList>
      </main>

      {/* Schedule Window Modal */}
      <Sheet
        open={scheduleSheetOpen}
        variant="modal"
        title="调整自动运行窗口"
        subtitle="服务会在每日此时间段内随机触发托管任务"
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
            <Button variant="secondary" size="sm" onClick={() => setScheduleSheetOpen(false)}>
              取消
            </Button>
            <Button type="submit" variant="primary" size="sm" loading={savingSchedule}>
              保存窗口
            </Button>
          </div>
        </form>
      </Sheet>
    </section>
  );
}
