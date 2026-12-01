import { useState } from 'react';
import {
  Activity,
  CheckCircle2,
  Clock,
  Loader2,
  Menu,
  Play,
  RefreshCw,
  ShieldAlert,
  Sparkles,
  Terminal,
  Trash2,
  XCircle,
} from 'lucide-react';
import {
  AccountDto,
  LedgerEntryDto,
  SignHealthDto,
  StatusTaskDto,
  TaskAllowlistDto,
  TaskMetaDto,
  TaskRunDto,
} from '../api';
import { ActivityRing } from './ActivityRing';
import { QqAvatar } from './QqAvatar';
import { PetPanel } from './PetPanel';

interface AccountDetailProps {
  account: AccountDto;
  tasks: TaskMetaDto[];
  ledger: LedgerEntryDto[];
  remoteStatus: StatusTaskDto[] | undefined;
  remoteError: Error | null;
  runs: TaskRunDto[];
  logs: string[];
  signHealth?: SignHealthDto;
  runningKey: string | null;
  reconciling: boolean;
  onRunAll: (force: boolean) => void;
  onRunSingle: (taskKey: string) => void;
  onReconcile: () => void;
  onToggleTasks: (uin: string, enabled: boolean) => void;
  onPresence: (uin: string, action: 'online' | 'offline' | 'auto') => void;
  allowlist?: TaskAllowlistDto;
  onToggleAllow: (taskKey: string, enabled: boolean) => void;
  onRelogin: (uin: string) => void;
  onDelete: (uin: string) => void;
  onRefreshRemote: () => void;
  onOpenMobileSidebar: () => void;
}

type TabKey = 'overview' | 'remote' | 'activity' | 'pet';

function windowStageLabel(stage?: string) {
  switch (stage) {
    case 'OFFLINE_WINDOW':
      return '窗外（未建连）';
    case 'ONLINE_WAITING_RUN':
      return '在线等待执行';
    case 'ONLINE_ACTIVE':
      return '在线（已到执行点）';
    case 'WINDOW_OFF':
      return '窗口已关闭（常在线）';
    default:
      return '';
  }
}

function stateBadge(state?: string) {
  switch (state) {
    case 'DONE':
      return { label: '已完成', bg: 'rgba(52, 199, 89, 0.14)', color: 'var(--apple-green)', Icon: CheckCircle2 };
    case 'PENDING':
      return { label: '待对账', bg: 'rgba(255, 149, 0, 0.14)', color: 'var(--apple-orange)', Icon: Clock };
    case 'FAILED':
      return { label: '失败', bg: 'rgba(255, 59, 48, 0.14)', color: 'var(--apple-red)', Icon: XCircle };
    default:
      return { label: '未执行', bg: 'var(--apple-surface-secondary)', color: 'var(--apple-text-tertiary)', Icon: Sparkles };
  }
}

export function AccountDetail({
  account,
  tasks,
  ledger,
  remoteStatus,
  remoteError,
  runs,
  logs,
  signHealth,
  runningKey,
  reconciling,
  onRunAll,
  onRunSingle,
  onReconcile,
  onToggleTasks,
  onPresence,
  allowlist,
  onToggleAllow,
  onRelogin,
  onDelete,
  onRefreshRemote,
  onOpenMobileSidebar,
}: AccountDetailProps) {
  const [tab, setTab] = useState<TabKey>(() => {
    const requested = new URLSearchParams(window.location.search).get('tab');
    return requested === 'pet' || requested === 'remote' || requested === 'activity' ? requested : 'overview';
  });
  const [remoteFilter, setRemoteFilter] = useState<'all' | 'undone' | 'vip'>('all');
  const [logFilter, setLogFilter] = useState('');

  const ledgerByKey = new Map(ledger.map((e) => [e.taskKey, e]));
  const categories = Array.from(new Set(tasks.map((t) => t.category)));
  const allowedSet = new Set(allowlist?.allowed ?? tasks.map((t) => t.key));
  const lastRun = runs[0];

  const filteredRemote = (remoteStatus ?? []).filter((t) => {
    if (remoteFilter === 'undone') return !t.done;
    if (remoteFilter === 'vip') return t.vipTask;
    return true;
  });

  const filteredLogs = logs.filter((line) =>
    logFilter.trim() ? line.toLowerCase().includes(logFilter.trim().toLowerCase()) : true,
  );

  return (
    <div className="flex h-full flex-1 flex-col overflow-hidden">
      {/* Sticky Vibrancy Header */}
      <header
        className="apple-vibrancy sticky top-0 z-20 border-b px-5 py-4 lg:px-8"
        style={{
          backgroundColor: 'var(--apple-header)',
          borderColor: 'var(--apple-separator)',
        }}
      >
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div className="flex items-center gap-3.5">
            <button
              onClick={onOpenMobileSidebar}
              className="rounded-xl p-2 lg:hidden"
              style={{ backgroundColor: 'var(--apple-surface-secondary)' }}
              aria-label="打开账号列表"
            >
              <Menu className="h-4 w-4" />
            </button>
            <QqAvatar uin={account.uin} nickname={account.nickname} size={44} className="shadow-xs" />
            <div>
              <div className="flex items-center gap-2">
                <h1 className="text-[20px] font-semibold tracking-tight">
                  {account.nickname && account.nickname !== account.uin ? account.nickname : account.uin}
                </h1>
                <span
                  className="rounded-full px-2.5 py-0.5 text-[11px] font-medium"
                  style={{
                    backgroundColor: account.online ? 'rgba(52, 199, 89, 0.14)' : 'var(--apple-surface-secondary)',
                    color: account.online ? 'var(--apple-green)' : 'var(--apple-text-secondary)',
                  }}
                >
                  {account.online ? '在线' : '离线'}
                  {account.presenceMode === 'MANUAL_ONLINE'
                    ? ' · 人工在线'
                    : account.presenceMode === 'MANUAL_OFFLINE'
                      ? ' · 人工离线'
                      : ''}
                </span>
              </div>
              <div className="tabular-nums text-[12px]" style={{ color: 'var(--apple-text-secondary)' }}>
                QQ {account.uin} · 设备 24091RPADC (HyperOS 4)
              </div>
              {account.dailyWindow ? (
                <div className="mt-0.5 flex flex-wrap items-center gap-1.5 text-[11px]" style={{ color: 'var(--apple-text-tertiary)' }}>
                  <Clock className="h-3 w-3" />
                  今日在线 {account.dailyWindow}
                  {account.windowStage ? ` · ${windowStageLabel(account.windowStage)}` : ''}
                </div>
              ) : null}
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <button
              onClick={() => onRunAll(false)}
              disabled={runningKey !== null}
              className="flex items-center gap-1.5 rounded-full px-4 py-2 text-[13px] font-semibold text-white transition-opacity hover:opacity-90 disabled:opacity-50"
              style={{ backgroundColor: 'var(--apple-blue)' }}
            >
              {runningKey === '__all__' ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <Play className="h-3.5 w-3.5" />}
              运行全部
            </button>
            <button
              onClick={onReconcile}
              disabled={reconciling}
              className="flex items-center gap-1.5 rounded-full px-3.5 py-2 text-[13px] font-medium transition-opacity hover:opacity-80 disabled:opacity-50"
              style={{
                backgroundColor: 'var(--apple-surface)',
                border: '0.5px solid var(--apple-border)',
              }}
            >
              <RefreshCw className={`h-3.5 w-3.5 ${reconciling ? 'animate-spin' : ''}`} />
              0x9172 对账
            </button>
            <button
              type="button"
              onClick={() => onToggleTasks(account.uin, !account.tasksEnabled)}
              className="flex items-center gap-2 rounded-full px-3.5 py-2 text-[13px] font-medium transition-opacity hover:opacity-80"
              style={{
                backgroundColor: 'var(--apple-surface)',
                border: '0.5px solid var(--apple-border)',
              }}
              title={account.tasksEnabled ? '每日任务已开启，点击关闭' : '每日任务已关闭，点击开启'}
            >
              <span
                className="relative inline-flex h-[18px] w-8 rounded-full transition-colors"
                style={{
                  backgroundColor: account.tasksEnabled ? 'var(--apple-green)' : 'var(--apple-surface-secondary)',
                }}
              >
                <span
                  className="absolute top-[2px] h-[14px] w-[14px] rounded-full bg-white transition-all"
                  style={{ left: account.tasksEnabled ? '16px' : '2px' }}
                />
              </span>
              每日任务
            </button>
            <button
              type="button"
              onClick={() => onPresence(account.uin, 'online')}
              className="rounded-full px-3.5 py-2 text-[13px] font-medium transition-opacity hover:opacity-80"
              style={{
                backgroundColor: 'var(--apple-surface)',
                border: '0.5px solid var(--apple-border)',
              }}
              title="强制保持在线（忽略每日窗口）"
            >
              上线
            </button>
            <button
              type="button"
              onClick={() => onPresence(account.uin, 'offline')}
              className="rounded-full px-3.5 py-2 text-[13px] font-medium transition-opacity hover:opacity-80"
              style={{
                backgroundColor: 'var(--apple-surface)',
                border: '0.5px solid var(--apple-border)',
              }}
              title="强制下线（窗内也不自动重连）"
            >
              下线
            </button>
            {account.presenceMode && account.presenceMode !== 'AUTO' ? (
              <button
                type="button"
                onClick={() => onPresence(account.uin, 'auto')}
                className="rounded-full px-3.5 py-2 text-[13px] font-medium transition-opacity hover:opacity-80"
                style={{
                  backgroundColor: 'var(--apple-surface)',
                  border: '0.5px solid var(--apple-border)',
                }}
                title="恢复每日随机在线窗口调度"
              >
                恢复自动
              </button>
            ) : null}
            <button
              onClick={() => onRelogin(account.uin)}
              className="rounded-full px-3.5 py-2 text-[13px] font-medium transition-opacity hover:opacity-80"
              style={{
                backgroundColor: 'var(--apple-surface)',
                border: '0.5px solid var(--apple-border)',
              }}
            >
              重新登录
            </button>
            <button
              onClick={() => onDelete(account.uin)}
              className="rounded-full p-2 transition-opacity hover:opacity-80"
              style={{
                backgroundColor: 'var(--apple-surface)',
                border: '0.5px solid var(--apple-border)',
                color: 'var(--apple-red)',
              }}
              title="删除账号"
              aria-label="删除账号"
            >
              <Trash2 className="h-4 w-4" />
            </button>
          </div>
        </div>

        {/* Apple Segmented Control */}
        <div className="mt-4 inline-grid grid-cols-4 rounded-xl p-1" style={{ backgroundColor: 'var(--apple-surface-secondary)' }}>
          {(
            [
              ['overview', '今日任务'],
              ['remote', '0x9172 远端'],
              ['activity', '活动与日志'],
              ['pet', 'QQ 宠物'],
            ] as const
          ).map(([key, label]) => (
            <button
              key={key}
              onClick={() => setTab(key)}
              className="rounded-lg px-4 py-1.5 text-[13px] font-medium transition-all"
              style={{
                backgroundColor: tab === key ? 'var(--apple-surface)' : 'transparent',
                boxShadow: tab === key ? '0 1px 3px rgba(0,0,0,0.08)' : 'none',
              }}
            >
              {label}
            </button>
          ))}
        </div>
      </header>

      {account.verifyReason && (
        <div
          className="flex flex-wrap items-center gap-2 border-b px-5 py-2.5 text-[12px] lg:px-8"
          style={{
            backgroundColor: 'rgba(255, 149, 0, 0.12)',
            borderColor: 'var(--apple-separator)',
          }}
        >
          <ShieldAlert className="h-3.5 w-3.5 shrink-0" style={{ color: 'var(--apple-orange)' }} />
          <span className="font-semibold" style={{ color: 'var(--apple-orange)' }}>
            自动恢复已熔断，需人工重新登录
          </span>
          <span className="min-w-0 flex-1 truncate" style={{ color: 'var(--apple-text-secondary)' }} title={account.verifyReason}>
            {account.verifyReason}
          </span>
          <button
            onClick={() => onRelogin(account.uin)}
            className="shrink-0 rounded-full px-3 py-1 text-[12px] font-semibold text-white transition-opacity hover:opacity-90"
            style={{ backgroundColor: 'var(--apple-orange)' }}
          >
            重新登录
          </button>
        </div>
      )}

      {/* Scrollable Body */}
      <main className="flex-1 overflow-y-auto px-5 py-6 lg:px-8">
        {tab === 'overview' && (
          <div className="mx-auto max-w-5xl space-y-6">
            {/* Bento Overview Cards */}
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-4">
              <div className="apple-card flex items-center justify-between p-4">
                <div>
                  <div className="text-[12px] font-medium" style={{ color: 'var(--apple-text-secondary)' }}>
                    今日任务进度
                  </div>
                  <div className="tabular-nums mt-1 text-[24px] font-semibold">
                    {account.doneCount}
                    <span className="text-[14px] font-normal" style={{ color: 'var(--apple-text-tertiary)' }}>
                      {' '}/ {account.totalCount}
                    </span>
                  </div>
                </div>
                <ActivityRing done={account.doneCount} total={account.totalCount} size={46} strokeWidth={5} />
              </div>

              <div className="apple-card p-4">
                <div className="text-[12px] font-medium" style={{ color: 'var(--apple-text-secondary)' }}>
                  签名网关
                </div>
                <div className="mt-1 flex items-center gap-2 text-[17px] font-semibold">
                  <span
                    className="h-2.5 w-2.5 rounded-full"
                    style={{ backgroundColor: signHealth?.healthy ? 'var(--apple-green)' : 'var(--apple-red)' }}
                  />
                  {signHealth?.healthy ? 'Unidbg 正常' : '异常'}
                </div>
                <div className="truncate pt-0.5 text-[11px]" style={{ color: 'var(--apple-text-tertiary)' }}>
                  {signHealth?.url || '未配置'}
                </div>
              </div>

              <div className="apple-card p-4">
                <div className="text-[12px] font-medium" style={{ color: 'var(--apple-text-secondary)' }}>
                  风控健康度
                </div>
                <div
                  className="mt-1 flex items-center gap-1.5 text-[17px] font-semibold"
                  style={{ color: account.riskRestricted ? 'var(--apple-red)' : 'var(--apple-green)' }}
                >
                  {account.riskRestricted ? (
                    <>
                      <ShieldAlert className="h-4 w-4" />
                      写操作受限 (-10201)
                    </>
                  ) : (
                    <>
                      <CheckCircle2 className="h-4 w-4" />
                      状态正常
                    </>
                  )}
                </div>
                <div className="pt-0.5 text-[11px]" style={{ color: 'var(--apple-text-tertiary)' }}>
                  {account.riskRestricted ? '建议暂缓写操作，等待冷却' : '未检测到写封禁错误'}
                </div>
              </div>

              <div className="apple-card p-4">
                <div className="text-[12px] font-medium" style={{ color: 'var(--apple-text-secondary)' }}>
                  最近执行
                </div>
                <div className="tabular-nums mt-1 text-[17px] font-semibold">
                  {lastRun ? `${lastRun.durationMs} ms` : '暂无记录'}
                </div>
                <div className="truncate pt-0.5 text-[11px]" style={{ color: 'var(--apple-text-tertiary)' }}>
                  {lastRun ? `${lastRun.taskKey} · ${new Date(lastRun.createdAt).toLocaleTimeString()}` : '点击右上角运行'}
                </div>
              </div>
            </div>

            {/* Inset Grouped Task Lists */}
            <div className="px-1 text-[11px]" style={{ color: 'var(--apple-text-tertiary)' }}>
              {allowlist?.customized
                ? '每日任务：自定义（绿色开关 = 纳入每日自动执行）'
                : '每日任务：默认（手动任务如元宝默认关闭，可单独打开）'}
            </div>
            {categories.map((cat) => {
              const items = tasks.filter((t) => t.category === cat);
              return (
                <section key={cat}>
                  <h2
                    className="mb-2 px-1 text-[13px] font-semibold"
                    style={{ color: 'var(--apple-text-secondary)' }}
                  >
                    {cat}
                  </h2>
                  <div className="apple-card divide-y overflow-hidden" style={{ borderColor: 'var(--apple-separator)' }}>
                    {items.map((task) => {
                      const entry = ledgerByKey.get(task.key);
                      const badge = stateBadge(entry?.state);
                      const BadgeIcon = badge.Icon;
                      const isRunning = runningKey === task.key || runningKey === '__all__';
                      return (
                        <div
                          key={task.key}
                          className="flex flex-wrap items-center justify-between gap-3 px-4 py-3.5"
                          style={{ borderColor: 'var(--apple-separator)' }}
                        >
                          <div className="min-w-0 flex-1">
                            <div className="flex items-center gap-2.5">
                              <span className="text-[14px] font-medium">{task.title}</span>
                              <span
                                className="inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[11px] font-medium"
                                style={{ backgroundColor: badge.bg, color: badge.color }}
                              >
                                <BadgeIcon className="h-3 w-3" />
                                {badge.label}
                              </span>
                              <span
                                className="tabular-nums text-[11px]"
                                style={{ color: 'var(--apple-text-tertiary)' }}
                              >
                                {task.key}
                              </span>
                            </div>
                            <div
                              className="mt-1 truncate text-[12px]"
                              style={{ color: 'var(--apple-text-secondary)' }}
                            >
                              {entry?.detail || '今日尚未执行'}
                            </div>
                          </div>

                          <button
                            onClick={() => onToggleAllow(task.key, !allowedSet.has(task.key))}
                            title={
                              allowedSet.has(task.key)
                                ? '每日自动执行中，点击移出'
                                : '未纳入每日任务，点击加入（手动任务也可用「执行」单独跑）'
                            }
                            className="flex shrink-0 items-center gap-1.5 text-[11px] font-medium"
                            style={{
                              color: allowedSet.has(task.key)
                                ? 'var(--apple-green)'
                                : 'var(--apple-text-tertiary)',
                            }}
                          >
                            <span
                              className="relative inline-block h-[18px] w-[30px] rounded-full transition-colors"
                              style={{
                                backgroundColor: allowedSet.has(task.key)
                                  ? 'var(--apple-green)'
                                  : 'var(--apple-surface-secondary)',
                              }}
                            >
                              <span
                                className="absolute top-[2px] h-[14px] w-[14px] rounded-full bg-white transition-all"
                                style={{ left: allowedSet.has(task.key) ? '14px' : '2px' }}
                              />
                            </span>
                            每日
                          </button>

                          <button
                            onClick={() => onRunSingle(task.key)}
                            disabled={runningKey !== null}
                            className="flex shrink-0 items-center gap-1 rounded-full px-3 py-1.5 text-[12px] font-medium transition-opacity hover:opacity-80 disabled:opacity-50"
                            style={{
                              backgroundColor: 'var(--apple-surface-secondary)',
                              color: 'var(--apple-blue)',
                            }}
                          >
                            {isRunning ? <Loader2 className="h-3 w-3 animate-spin" /> : <Play className="h-3 w-3" />}
                            执行
                          </button>
                        </div>
                      );
                    })}
                  </div>
                </section>
              );
            })}
          </div>
        )}

        {tab === 'remote' && (
          <div className="mx-auto max-w-5xl space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="inline-grid grid-cols-3 rounded-xl p-1" style={{ backgroundColor: 'var(--apple-surface-secondary)' }}>
                {(
                  [
                    ['all', '全部'],
                    ['undone', '未完成'],
                    ['vip', 'VIP 任务'],
                  ] as const
                ).map(([k, label]) => (
                  <button
                    key={k}
                    onClick={() => setRemoteFilter(k)}
                    className="rounded-lg px-3.5 py-1 text-[12px] font-medium"
                    style={{
                      backgroundColor: remoteFilter === k ? 'var(--apple-surface)' : 'transparent',
                      boxShadow: remoteFilter === k ? '0 1px 2px rgba(0,0,0,0.06)' : 'none',
                    }}
                  >
                    {label}
                  </button>
                ))}
              </div>
              <button
                onClick={onRefreshRemote}
                className="flex items-center gap-1.5 rounded-full px-3.5 py-1.5 text-[12px] font-medium"
                style={{
                  backgroundColor: 'var(--apple-surface)',
                  border: '0.5px solid var(--apple-border)',
                }}
              >
                <RefreshCw className="h-3.5 w-3.5" />
                刷新 0x9172
              </button>
            </div>

            {remoteError ? (
              <div className="apple-card p-5 text-[13px]" style={{ color: 'var(--apple-red)' }}>
                无法获取 0x9172 远端状态：{remoteError.message}
              </div>
            ) : (
              <div className="apple-card divide-y overflow-hidden" style={{ borderColor: 'var(--apple-separator)' }}>
                {filteredRemote.length === 0 ? (
                  <div className="p-6 text-center text-[13px]" style={{ color: 'var(--apple-text-tertiary)' }}>
                    暂无匹配任务
                  </div>
                ) : (
                  filteredRemote.map((item) => (
                    <div
                      key={item.id}
                      className="flex items-center justify-between px-4 py-3"
                      style={{ borderColor: 'var(--apple-separator)' }}
                    >
                      <div>
                        <div className="flex items-center gap-2">
                          <span className="text-[14px] font-medium">{item.title || `任务 #${item.id}`}</span>
                          {item.vipTask && (
                            <span
                              className="rounded-full px-2 py-0.5 text-[10px] font-semibold"
                              style={{ backgroundColor: 'rgba(255, 149, 0, 0.14)', color: 'var(--apple-orange)' }}
                            >
                              VIP
                            </span>
                          )}
                        </div>
                        <div className="tabular-nums text-[11px]" style={{ color: 'var(--apple-text-tertiary)' }}>
                          ID: {item.id} · status={item.status}
                        </div>
                      </div>
                      <span
                        className="rounded-full px-2.5 py-0.5 text-[11px] font-medium"
                        style={{
                          backgroundColor: item.done ? 'rgba(52, 199, 89, 0.14)' : 'var(--apple-surface-secondary)',
                          color: item.done ? 'var(--apple-green)' : 'var(--apple-text-secondary)',
                        }}
                      >
                        {item.done ? '已完成' : '未完成'}
                      </span>
                    </div>
                  ))
                )}
              </div>
            )}
          </div>
        )}

        {tab === 'pet' && <PetPanel uin={account.uin} />}

        {tab === 'activity' && (
          <div className="mx-auto max-w-5xl space-y-6">
            <section>
              <div className="mb-2 flex items-center gap-2 px-1 text-[13px] font-semibold" style={{ color: 'var(--apple-text-secondary)' }}>
                <Activity className="h-4 w-4" />
                近期执行记录
              </div>
              <div className="apple-card divide-y overflow-hidden" style={{ borderColor: 'var(--apple-separator)' }}>
                {runs.length === 0 ? (
                  <div className="p-6 text-center text-[13px]" style={{ color: 'var(--apple-text-tertiary)' }}>
                    暂无执行记录
                  </div>
                ) : (
                  runs.map((r) => (
                    <div
                      key={r.id}
                      className="flex flex-wrap items-center justify-between gap-2 px-4 py-3 text-[13px]"
                      style={{ borderColor: 'var(--apple-separator)' }}
                    >
                      <div className="min-w-0 flex-1">
                        <div className="flex items-center gap-2">
                          <span className="font-medium">{r.taskKey}</span>
                          <span
                            className="rounded-full px-2 py-0.5 text-[10px] font-semibold"
                            style={{
                              backgroundColor: r.ok
                                ? 'rgba(52, 199, 89, 0.14)'
                                : r.pending
                                  ? 'rgba(255, 149, 0, 0.14)'
                                  : 'rgba(255, 59, 48, 0.14)',
                              color: r.ok
                                ? 'var(--apple-green)'
                                : r.pending
                                  ? 'var(--apple-orange)'
                                  : 'var(--apple-red)',
                            }}
                          >
                            {r.ok ? 'OK' : r.pending ? 'PENDING' : 'FAILED'}
                          </span>
                        </div>
                        <div className="truncate text-[12px]" style={{ color: 'var(--apple-text-secondary)' }}>
                          {r.detail}
                        </div>
                      </div>
                      <div className="tabular-nums text-right text-[11px]" style={{ color: 'var(--apple-text-tertiary)' }}>
                        <div>{r.durationMs} ms</div>
                        <div>{new Date(r.createdAt).toLocaleTimeString()}</div>
                      </div>
                    </div>
                  ))
                )}
              </div>
            </section>

            <section>
              <div className="mb-2 flex flex-wrap items-center justify-between gap-2 px-1">
                <div className="flex items-center gap-2 text-[13px] font-semibold" style={{ color: 'var(--apple-text-secondary)' }}>
                  <Terminal className="h-4 w-4" />
                  服务实时日志
                </div>
                <input
                  type="text"
                  value={logFilter}
                  onChange={(e) => setLogFilter(e.target.value)}
                  placeholder="过滤日志关键词..."
                  className="rounded-full px-3 py-1 text-[12px] outline-none"
                  style={{
                    backgroundColor: 'var(--apple-surface)',
                    border: '0.5px solid var(--apple-border)',
                  }}
                />
              </div>
              <pre
                className="apple-card max-h-[340px] overflow-auto p-4 font-mono text-[11.5px] leading-relaxed"
                style={{ color: 'var(--apple-text-secondary)' }}
              >
                {filteredLogs.length > 0 ? filteredLogs.join('\n') : '暂无匹配日志'}
              </pre>
            </section>
          </div>
        )}
      </main>
    </div>
  );
}
