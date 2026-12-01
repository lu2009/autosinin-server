import { useEffect, useMemo, useRef, useState } from 'react';
import {
  Activity,
  AlertTriangle,
  ArrowRight,
  Check,
  Clock,
  Copy,
  Menu,
  Play,
  Server,
  ShieldAlert,
  Terminal,
  Users,
} from 'lucide-react';
import { AccountDto, HealthDto, SchedulerDto, SignHealthDto } from '../api';
import { ActivityRing } from './ActivityRing';
import { QqAvatar } from './QqAvatar';
import { Badge } from './ui/Badge';
import { Button } from './ui/Button';

interface GlobalOverviewProps {
  accounts: AccountDto[];
  health?: HealthDto;
  signHealth?: SignHealthDto;
  scheduler?: SchedulerDto;
  logs: string[];
  onSelectAccount: (uin: string) => void;
  onRelogin: (uin: string) => void;
  onRunAccount: (uin: string) => Promise<void>;
  onAddAccount: () => void;
  onOpenMobileSidebar: () => void;
}

function classifyLogLine(line: string): 'error' | 'warn' | 'success' | 'normal' {
  const upper = line.toUpperCase();
  if (upper.includes('ERROR') || upper.includes('FAIL') || upper.includes('EXCEPTION') || line.includes('失败')) {
    return 'error';
  }
  if (upper.includes('WARN') || line.includes('风控') || line.includes('熔断')) {
    return 'warn';
  }
  if (upper.includes('DONE') || line.includes('已上线') || line.includes('完成')) {
    return 'success';
  }
  return 'normal';
}

export function GlobalOverview({
  accounts,
  health,
  signHealth,
  scheduler,
  logs,
  onSelectAccount,
  onRelogin,
  onRunAccount,
  onAddAccount,
  onOpenMobileSidebar,
}: GlobalOverviewProps) {
  const [logFilter, setLogFilter] = useState('');
  const [logLevel, setLogLevel] = useState<'all' | 'warn_err'>('all');
  const [autoScroll, setAutoScroll] = useState(true);
  const [copied, setCopied] = useState(false);
  const [runningUin, setRunningUin] = useState<string | null>(null);
  const logBoxRef = useRef<HTMLDivElement | null>(null);

  const onlineCount = accounts.filter((a) => a.online).length;
  const issueAccounts = accounts.filter((a) => Boolean(a.verifyReason) || a.riskRestricted);
  const totalDone = accounts.reduce((sum, a) => sum + a.doneCount, 0);
  const totalTasks = accounts.reduce((sum, a) => sum + a.totalCount, 0);
  const signOk = Boolean(signHealth?.configured && signHealth?.healthy);

  const filteredLogs = useMemo(() => {
    const kw = logFilter.trim().toLowerCase();
    return logs.filter((line) => {
      if (logLevel === 'warn_err') {
        const cls = classifyLogLine(line);
        if (cls !== 'error' && cls !== 'warn') return false;
      }
      return kw ? line.toLowerCase().includes(kw) : true;
    });
  }, [logs, logFilter, logLevel]);

  useEffect(() => {
    if (!autoScroll || !logBoxRef.current) return;
    logBoxRef.current.scrollTop = logBoxRef.current.scrollHeight;
  }, [filteredLogs, autoScroll]);

  const handleCopyLogs = async () => {
    try {
      await navigator.clipboard.writeText(filteredLogs.join('\n'));
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      // ignore clipboard errors
    }
  };

  return (
    <div className="flex h-full flex-1 flex-col overflow-hidden">
      <header
        className="aev-vibrancy sticky top-0 z-20 border-b px-5 py-4 lg:px-8"
        style={{
          backgroundColor: 'var(--aev-header)',
          borderColor: 'var(--aev-line)',
        }}
      >
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <button
              type="button"
              onClick={onOpenMobileSidebar}
              className="rounded-xl border border-[var(--aev-line)] bg-[var(--aev-surface)] p-2 lg:hidden"
              aria-label="打开侧边栏"
            >
              <Menu className="h-4 w-4" />
            </button>
            <div>
              <div className="flex items-center gap-2">
                <h1 className="text-[20px] font-semibold tracking-tight text-[var(--aev-ink)]">控制台总览</h1>
                <Badge tone={signOk ? 'success' : 'danger'}>
                  <Server className="h-3 w-3" />
                  {signOk ? '签名网关正常' : '签名网关离线'}
                </Badge>
              </div>
              <p className="mt-0.5 text-[12px] text-[var(--aev-muted)]">
                {health?.day ?? '—'} · 传输模式 {health?.transportType ?? '—'} · 每日调度{' '}
                {scheduler ? `${scheduler.windowStart} – ${scheduler.windowEnd}` : '—'}
              </p>
            </div>
          </div>

          <Button variant="primary" size="md" onClick={onAddAccount}>
            添加 / 登录账号
          </Button>
        </div>
      </header>

      <main className="aev-scroll flex-1 overflow-y-auto px-5 py-6 lg:px-8">
        <div className="mx-auto max-w-5xl space-y-6">
          {/* Bento 指标卡 */}
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-4">
            <div className="aev-card flex items-center justify-between p-4">
              <div>
                <div className="text-[12px] font-medium text-[var(--aev-muted)]">托管账号</div>
                <div className="tabular-nums mt-1 text-[24px] font-semibold text-[var(--aev-ink)]">
                  {onlineCount}
                  <span className="text-[13px] font-normal text-[var(--aev-faint)]"> / {accounts.length} 在线</span>
                </div>
              </div>
              <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-[var(--aev-accent-soft)] text-[var(--aev-accent)]">
                <Users className="h-5 w-5" />
              </div>
            </div>

            <div className="aev-card flex items-center justify-between p-4">
              <div>
                <div className="text-[12px] font-medium text-[var(--aev-muted)]">全量任务进度</div>
                <div className="tabular-nums mt-1 text-[24px] font-semibold text-[var(--aev-ink)]">
                  {totalDone}
                  <span className="text-[13px] font-normal text-[var(--aev-faint)]"> / {totalTasks}</span>
                </div>
              </div>
              <ActivityRing done={totalDone} total={totalTasks} size={44} strokeWidth={5} color="var(--aev-accent)" />
            </div>

            <div className="aev-card p-4">
              <div className="text-[12px] font-medium text-[var(--aev-muted)]">待处理异常</div>
              <div
                className="tabular-nums mt-1 flex items-center gap-2 text-[24px] font-semibold"
                style={{ color: issueAccounts.length > 0 ? 'var(--aev-warning)' : 'var(--aev-success)' }}
              >
                {issueAccounts.length}
                <span className="text-[12px] font-medium text-[var(--aev-muted)]">
                  {issueAccounts.length > 0 ? '个账号需关注' : '全部健康'}
                </span>
              </div>
            </div>

            <div className="aev-card p-4">
              <div className="text-[12px] font-medium text-[var(--aev-muted)]">下次自动调度</div>
              <div className="tabular-nums mt-1 flex items-center gap-1.5 text-[17px] font-semibold text-[var(--aev-ink)]">
                <Clock className="h-4 w-4 text-[var(--aev-accent)]" />
                {scheduler?.nextRunAt
                  ? new Date(scheduler.nextRunAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
                  : '未排期'}
              </div>
              <div className="mt-0.5 text-[11px] text-[var(--aev-faint)]">
                窗口 {scheduler?.windowStart ?? '--:--'} – {scheduler?.windowEnd ?? '--:--'}
              </div>
            </div>
          </div>

          {/* 异常账号优先提醒 */}
          {issueAccounts.length > 0 && (
            <section className="space-y-2.5">
              <div className="aev-section-label flex items-center gap-1.5">
                <AlertTriangle className="h-3.5 w-3.5 text-[var(--aev-warning)]" />
                需关注账号
              </div>
              <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
                {issueAccounts.map((acc) => (
                  <div
                    key={acc.uin}
                    className="aev-card flex items-center justify-between gap-3 p-4"
                    style={{
                      borderColor: acc.riskRestricted ? 'var(--aev-danger)' : 'var(--aev-warning)',
                    }}
                  >
                    <div className="flex min-w-0 items-center gap-3">
                      <QqAvatar uin={acc.uin} nickname={acc.nickname} size={38} />
                      <div className="min-w-0">
                        <div className="flex items-center gap-2">
                          <span className="truncate text-[14px] font-semibold text-[var(--aev-ink)]">
                            {acc.nickname && acc.nickname !== acc.uin ? acc.nickname : acc.uin}
                          </span>
                          {acc.riskRestricted && (
                            <Badge tone="danger" icon={<ShieldAlert className="h-3 w-3" />}>
                              风控受限
                            </Badge>
                          )}
                          {acc.verifyReason && <Badge tone="warning">需重新登录</Badge>}
                        </div>
                        <p className="mt-0.5 truncate text-[12px] text-[var(--aev-muted)]" title={acc.verifyReason}>
                          {acc.verifyReason || '检测到写操作受限 (-10201)，建议暂缓写操作'}
                        </p>
                      </div>
                    </div>
                    <div className="flex shrink-0 items-center gap-1.5">
                      {acc.verifyReason ? (
                        <Button variant="primary" size="sm" onClick={() => onRelogin(acc.uin)}>
                          重新登录
                        </Button>
                      ) : (
                        <Button variant="secondary" size="sm" onClick={() => onSelectAccount(acc.uin)}>
                          查看
                        </Button>
                      )}
                    </div>
                  </div>
                ))}
              </div>
            </section>
          )}

          {/* 账号状态矩阵 */}
          <section className="space-y-2.5">
            <div className="aev-section-label flex items-center gap-1.5">
              <Activity className="h-3.5 w-3.5" />
              账号状态一览
            </div>
            {accounts.length === 0 ? (
              <div className="aev-card p-8 text-center text-[13px] text-[var(--aev-muted)]">
                暂无托管账号，点击右上角「添加 / 登录账号」开始使用。
              </div>
            ) : (
              <div className="aev-card divide-y divide-[var(--aev-line)] overflow-hidden">
                {accounts.map((acc) => (
                  <div
                    key={acc.uin}
                    className="flex flex-wrap items-center justify-between gap-3 px-4 py-3 transition-colors hover:bg-[var(--aev-sunken)]/60"
                  >
                    <button
                      type="button"
                      onClick={() => onSelectAccount(acc.uin)}
                      className="flex min-w-0 flex-1 cursor-pointer items-center gap-3 text-left"
                    >
                      <QqAvatar uin={acc.uin} nickname={acc.nickname} size={36} />
                      <div className="min-w-0 flex-1">
                        <div className="flex items-center gap-2">
                          <span className="truncate text-[14px] font-semibold text-[var(--aev-ink)]">
                            {acc.nickname && acc.nickname !== acc.uin ? acc.nickname : acc.uin}
                          </span>
                          <Badge tone={acc.online ? 'success' : 'neutral'}>
                            {acc.online ? '在线' : '离线'}
                          </Badge>
                          {!acc.tasksEnabled && <Badge tone="neutral">任务已停</Badge>}
                        </div>
                        <div className="tabular-nums mt-0.5 truncate text-[11.5px] text-[var(--aev-muted)]">
                          QQ {acc.uin}
                          {acc.dailyWindow ? ` · 今日窗口 ${acc.dailyWindow}` : ''}
                        </div>
                      </div>
                    </button>

                    <div className="flex items-center gap-3">
                      <div className="flex items-center gap-2">
                        <span className="tabular-nums text-[12px] font-semibold text-[var(--aev-muted)]">
                          {acc.doneCount}/{acc.totalCount}
                        </span>
                        <ActivityRing
                          done={acc.doneCount}
                          total={acc.totalCount}
                          size={24}
                          strokeWidth={3}
                          color="var(--aev-accent)"
                        />
                      </div>
                      <Button
                        variant="secondary"
                        size="sm"
                        icon={<Play className="h-3 w-3" />}
                        loading={runningUin === acc.uin}
                        onClick={async () => {
                          setRunningUin(acc.uin);
                          try {
                            await onRunAccount(acc.uin);
                          } finally {
                            setRunningUin(null);
                          }
                        }}
                      >
                        运行
                      </Button>
                      <Button
                        variant="ghost"
                        size="sm"
                        onClick={() => onSelectAccount(acc.uin)}
                        aria-label={`进入 ${acc.uin} 详情`}
                      >
                        <ArrowRight className="h-4 w-4" />
                      </Button>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </section>

          {/* 全局实时日志控制台 */}
          <section className="space-y-2.5">
            <div className="flex flex-wrap items-center justify-between gap-2 px-1">
              <div className="flex items-center gap-2 text-[12px] font-semibold tracking-wide text-[var(--aev-muted)]">
                <Terminal className="h-3.5 w-3.5" />
                全局服务实时日志
                <span className="tabular-nums text-[11px] font-normal text-[var(--aev-faint)]">
                  ({filteredLogs.length} 行)
                </span>
              </div>
              <div className="flex flex-wrap items-center gap-2">
                <div className="aev-seg">
                  <button
                    type="button"
                    data-active={logLevel === 'all'}
                    onClick={() => setLogLevel('all')}
                  >
                    全部
                  </button>
                  <button
                    type="button"
                    data-active={logLevel === 'warn_err'}
                    onClick={() => setLogLevel('warn_err')}
                  >
                    仅警告/错误
                  </button>
                </div>
                <input
                  type="text"
                  value={logFilter}
                  onChange={(e) => setLogFilter(e.target.value)}
                  placeholder="过滤关键词或 QQ..."
                  className="aev-input !w-44 !rounded-full !py-1.5 !text-[12px]"
                />
                <Button
                  variant={autoScroll ? 'primary' : 'secondary'}
                  size="sm"
                  onClick={() => setAutoScroll((v) => !v)}
                >
                  {autoScroll ? '自动滚底: 开' : '自动滚底: 关'}
                </Button>
                <Button
                  variant="secondary"
                  size="sm"
                  icon={copied ? <Check className="h-3.5 w-3.5" /> : <Copy className="h-3.5 w-3.5" />}
                  onClick={handleCopyLogs}
                >
                  {copied ? '已复制' : '复制'}
                </Button>
              </div>
            </div>

            <div
              ref={logBoxRef}
              className="aev-card aev-scroll max-h-[360px] overflow-auto p-4 font-mono text-[11.5px] leading-relaxed"
              style={{ backgroundColor: 'var(--aev-sunken)' }}
            >
              {filteredLogs.length === 0 ? (
                <div className="py-6 text-center text-[var(--aev-faint)]">暂无匹配日志</div>
              ) : (
                filteredLogs.map((line, idx) => {
                  const cls = classifyLogLine(line);
                  const color =
                    cls === 'error'
                      ? 'var(--aev-danger)'
                      : cls === 'warn'
                        ? 'var(--aev-warning)'
                        : cls === 'success'
                          ? 'var(--aev-success)'
                          : 'var(--aev-muted)';
                  return (
                    <div key={idx} className="whitespace-pre-wrap break-all py-0.5" style={{ color }}>
                      {line}
                    </div>
                  );
                })
              )}
            </div>
          </section>
        </div>
      </main>
    </div>
  );
}
