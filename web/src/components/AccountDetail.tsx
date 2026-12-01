import { useEffect, useRef, useState } from 'react';
import {
  Activity,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Clock,
  Menu,
  MoreHorizontal,
  Play,
  RefreshCw,
  ShieldAlert,
  Sparkles,
  Trash2,
  UserCheck,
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
import { Badge, BadgeTone } from './ui/Badge';
import { Button } from './ui/Button';
import { SegmentedControl } from './ui/SegmentedControl';
import { Switch } from './ui/Switch';

export type AccountTabKey = 'overview' | 'remote' | 'activity' | 'pet';

interface AccountDetailProps {
  account: AccountDto;
  tab: AccountTabKey;
  onTabChange: (tab: AccountTabKey) => void;
  tasks: TaskMetaDto[];
  ledger: LedgerEntryDto[];
  remoteStatus: StatusTaskDto[] | undefined;
  remoteError: Error | null;
  runs: TaskRunDto[];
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

function stateBadge(state?: string): {
  label: string;
  tone: BadgeTone;
  Icon: typeof CheckCircle2;
} {
  switch (state) {
    case 'DONE':
      return { label: '已完成', tone: 'success', Icon: CheckCircle2 };
    case 'PENDING':
      return { label: '待对账', tone: 'warning', Icon: Clock };
    case 'FAILED':
      return { label: '失败', tone: 'danger', Icon: XCircle };
    default:
      return { label: '未执行', tone: 'neutral', Icon: Sparkles };
  }
}

export function AccountDetail({
  account,
  tab,
  onTabChange,
  tasks,
  ledger,
  remoteStatus,
  remoteError,
  runs,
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
  const [taskFilter, setTaskFilter] = useState<'all' | 'undone' | 'failed'>('all');
  const [expandedTask, setExpandedTask] = useState<string | null>(null);
  const [remoteFilter, setRemoteFilter] = useState<'all' | 'undone' | 'vip'>('all');
  const [runFilter, setRunFilter] = useState<'all' | 'failed'>('all');
  const [menuOpen, setMenuOpen] = useState(false);
  const menuRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    if (!menuOpen) return;
    const onClickOutside = (e: MouseEvent) => {
      if (menuRef.current && !menuRef.current.contains(e.target as Node)) {
        setMenuOpen(false);
      }
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setMenuOpen(false);
    };
    window.addEventListener('mousedown', onClickOutside);
    window.addEventListener('keydown', onKey);
    return () => {
      window.removeEventListener('mousedown', onClickOutside);
      window.removeEventListener('keydown', onKey);
    };
  }, [menuOpen]);

  const ledgerByKey = new Map(ledger.map((e) => [e.taskKey, e]));
  const categories = Array.from(new Set(tasks.map((t) => t.category)));
  const allowedSet = new Set(allowlist?.allowed ?? tasks.map((t) => t.key));
  const lastRun = runs[0];

  const presenceValue: 'auto' | 'online' | 'offline' =
    account.presenceMode === 'MANUAL_ONLINE'
      ? 'online'
      : account.presenceMode === 'MANUAL_OFFLINE'
        ? 'offline'
        : 'auto';

  const filteredRemote = (remoteStatus ?? []).filter((t) => {
    if (remoteFilter === 'undone') return !t.done;
    if (remoteFilter === 'vip') return t.vipTask;
    return true;
  });

  const filteredRuns = runs.filter((r) => (runFilter === 'failed' ? !r.ok && !r.pending : true));

  return (
    <div className="flex h-full flex-1 flex-col overflow-hidden">
      {/* Sticky Vibrancy Header */}
      <header
        className="aev-vibrancy sticky top-0 z-20 border-b px-5 py-3.5 lg:px-8"
        style={{
          backgroundColor: 'var(--aev-header)',
          borderColor: 'var(--aev-line)',
        }}
      >
        <div className="flex flex-wrap items-center justify-between gap-3">
          {/* 左侧：账号身份与状态 */}
          <div className="flex min-w-0 items-center gap-3">
            <button
              type="button"
              onClick={onOpenMobileSidebar}
              className="rounded-xl border border-[var(--aev-line)] bg-[var(--aev-surface)] p-2 lg:hidden"
              aria-label="打开账号列表"
            >
              <Menu className="h-4 w-4" />
            </button>
            <QqAvatar uin={account.uin} nickname={account.nickname} size={42} />
            <div className="min-w-0">
              <div className="flex flex-wrap items-center gap-2">
                <h1 className="truncate text-[19px] font-semibold tracking-tight text-[var(--aev-ink)]">
                  {account.nickname && account.nickname !== account.uin ? account.nickname : account.uin}
                </h1>
                <Badge tone={account.online ? 'success' : 'neutral'}>
                  {account.online ? '在线' : '离线'}
                  {account.presenceMode === 'MANUAL_ONLINE'
                    ? ' · 人工在线'
                    : account.presenceMode === 'MANUAL_OFFLINE'
                      ? ' · 人工离线'
                      : ''}
                </Badge>
                {!account.tasksEnabled && <Badge tone="neutral">每日任务已暂停</Badge>}
              </div>
              <div className="tabular-nums mt-0.5 flex flex-wrap items-center gap-x-2 text-[11.5px] text-[var(--aev-muted)]">
                <span>QQ {account.uin}</span>
                {account.dailyWindow ? (
                  <span className="inline-flex items-center gap-1 text-[var(--aev-faint)]">
                    · <Clock className="h-3 w-3" />
                    今日窗口 {account.dailyWindow}
                    {account.windowStage ? ` (${windowStageLabel(account.windowStage)})` : ''}
                  </span>
                ) : null}
              </div>
            </div>
          </div>

          {/* 右侧：收敛后的 3 组操作 */}
          <div className="flex flex-wrap items-center gap-2">
            <Button
              variant="primary"
              size="md"
              icon={<Play className="h-3.5 w-3.5" />}
              loading={runningKey === '__all__'}
              disabled={runningKey !== null}
              onClick={() => onRunAll(false)}
            >
              运行全部
            </Button>

            {/* 在线模式分段控制 */}
            <SegmentedControl
              value={presenceValue}
              onChange={(val) => onPresence(account.uin, val)}
              options={[
                { value: 'auto', label: '自动' },
                { value: 'online', label: '上线' },
                { value: 'offline', label: '下线' },
              ]}
            />

            {/* 更多操作下拉菜单 */}
            <div className="relative" ref={menuRef}>
              <Button
                variant="secondary"
                size="md"
                onClick={() => setMenuOpen((v) => !v)}
                aria-expanded={menuOpen}
                aria-label="更多账号操作"
                className="!px-2.5"
              >
                <MoreHorizontal className="h-4 w-4" />
              </Button>

              {menuOpen && (
                <div
                  className="aev-card aev-sheet absolute right-0 z-30 mt-2 w-56 p-1.5"
                  style={{ boxShadow: 'var(--aev-shadow-lg)' }}
                >
                  <button
                    type="button"
                    disabled={reconciling}
                    onClick={() => {
                      setMenuOpen(false);
                      onReconcile();
                    }}
                    className="flex w-full cursor-pointer items-center gap-2.5 rounded-xl px-3 py-2 text-left text-[13px] font-medium text-[var(--aev-ink)] hover:bg-[var(--aev-sunken)] disabled:opacity-50"
                  >
                    <RefreshCw className={`h-4 w-4 text-[var(--aev-muted)] ${reconciling ? 'animate-spin' : ''}`} />
                    <span>0x9172 远端对账</span>
                  </button>

                  <div className="flex items-center justify-between rounded-xl px-3 py-2 text-[13px] font-medium text-[var(--aev-ink)] hover:bg-[var(--aev-sunken)]">
                    <span>自动每日任务</span>
                    <Switch
                      checked={account.tasksEnabled}
                      onChange={(next) => onToggleTasks(account.uin, next)}
                    />
                  </div>

                  <button
                    type="button"
                    onClick={() => {
                      setMenuOpen(false);
                      onRelogin(account.uin);
                    }}
                    className="flex w-full cursor-pointer items-center gap-2.5 rounded-xl px-3 py-2 text-left text-[13px] font-medium text-[var(--aev-ink)] hover:bg-[var(--aev-sunken)]"
                  >
                    <UserCheck className="h-4 w-4 text-[var(--aev-muted)]" />
                    <span>重新登录 / 验证</span>
                  </button>

                  <div className="my-1 border-t border-[var(--aev-line)]" />

                  <button
                    type="button"
                    onClick={() => {
                      setMenuOpen(false);
                      onDelete(account.uin);
                    }}
                    className="flex w-full cursor-pointer items-center gap-2.5 rounded-xl px-3 py-2 text-left text-[13px] font-medium text-[var(--aev-danger)] hover:bg-[var(--aev-danger-soft)]"
                  >
                    <Trash2 className="h-4 w-4" />
                    <span>移除此账号</span>
                  </button>
                </div>
              )}
            </div>
          </div>
        </div>

        {/* 统一 Aevum 分段 Tab */}
        <div className="mt-3.5">
          <SegmentedControl
            value={tab}
            onChange={onTabChange}
            options={[
              { value: 'overview', label: '今日任务', badge: `${account.doneCount}/${account.totalCount}` },
              { value: 'remote', label: '0x9172 远端' },
              { value: 'activity', label: '执行记录', badge: runs.length || undefined },
              { value: 'pet', label: 'QQ 宠物' },
            ]}
          />
        </div>
      </header>

      {/* 异常熔断横幅 */}
      {account.verifyReason && (
        <div
          className="flex flex-wrap items-center gap-2 border-b px-5 py-2.5 text-[12px] lg:px-8"
          style={{
            backgroundColor: 'var(--aev-warning-soft)',
            borderColor: 'var(--aev-line)',
          }}
        >
          <ShieldAlert className="h-4 w-4 shrink-0 text-[var(--aev-warning)]" />
          <span className="font-semibold text-[var(--aev-warning)]">自动恢复已熔断，需人工重新登录</span>
          <span className="min-w-0 flex-1 truncate text-[var(--aev-muted)]" title={account.verifyReason}>
            {account.verifyReason}
          </span>
          <Button variant="primary" size="sm" onClick={() => onRelogin(account.uin)}>
            立即登录
          </Button>
        </div>
      )}

      {/* 主内容区 */}
      <main className="aev-scroll flex-1 overflow-y-auto px-5 py-6 lg:px-8">
        {tab === 'overview' && (
          <div className="mx-auto max-w-5xl space-y-6">
            {/* Aevum Hero 状态面板 */}
            <div className="aev-stage">
              <div className="flex flex-col gap-5 md:flex-row md:items-center md:justify-between">
                <div className="flex items-center gap-4">
                  <ActivityRing
                    done={account.doneCount}
                    total={account.totalCount}
                    size={64}
                    strokeWidth={6}
                    color="var(--aev-accent)"
                  />
                  <div>
                    <div className="text-[11.5px] font-semibold tracking-wider text-[var(--aev-muted)] uppercase">
                      今日任务总览
                    </div>
                    <div className="tabular-nums mt-0.5 flex items-baseline gap-2">
                      <span className="text-[28px] leading-none font-bold text-[var(--aev-ink)]">
                        {account.totalCount > 0
                          ? `${Math.round((account.doneCount / account.totalCount) * 100)}%`
                          : '0%'}
                      </span>
                      <span className="text-[13px] font-medium text-[var(--aev-muted)]">
                        已完成 {account.doneCount} / {account.totalCount} 项
                        {account.failedCount > 0 ? ` · ${account.failedCount} 项失败` : ''}
                      </span>
                    </div>
                    <div className="mt-1.5 text-[12px] text-[var(--aev-faint)]">
                      {lastRun
                        ? `最近执行：${lastRun.taskKey}（${lastRun.durationMs} ms · ${new Date(lastRun.createdAt).toLocaleTimeString()}）`
                        : '今日尚未触发手动执行，可点击右上角「运行全部」'}
                    </div>
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-2.5 sm:flex sm:items-stretch">
                  <div className="rounded-2xl border border-[var(--aev-line)] bg-[var(--aev-sunken)] px-3.5 py-2.5">
                    <div className="text-[11px] font-medium text-[var(--aev-muted)]">签名网关</div>
                    <div className="mt-1 flex items-center gap-1.5 text-[13px] font-semibold text-[var(--aev-ink)]">
                      <span
                        className="h-2 w-2 rounded-full"
                        style={{ backgroundColor: signHealth?.healthy ? 'var(--aev-success)' : 'var(--aev-danger)' }}
                      />
                      {signHealth?.healthy ? 'Unidbg 正常' : '离线异常'}
                    </div>
                  </div>

                  <div className="rounded-2xl border border-[var(--aev-line)] bg-[var(--aev-sunken)] px-3.5 py-2.5">
                    <div className="text-[11px] font-medium text-[var(--aev-muted)]">风控状态</div>
                    <div
                      className="mt-1 flex items-center gap-1.5 text-[13px] font-semibold"
                      style={{ color: account.riskRestricted ? 'var(--aev-danger)' : 'var(--aev-success)' }}
                    >
                      {account.riskRestricted ? (
                        <>
                          <ShieldAlert className="h-3.5 w-3.5" />
                          写受限 (-10201)
                        </>
                      ) : (
                        <>
                          <CheckCircle2 className="h-3.5 w-3.5" />
                          健康正常
                        </>
                      )}
                    </div>
                  </div>
                </div>
              </div>
            </div>

            {/* 筛选栏与提示 */}
            <div className="flex flex-wrap items-center justify-between gap-3 px-1">
              <div className="text-[12px] text-[var(--aev-muted)]">
                {allowlist?.customized
                  ? '每日任务：自定义（绿色开关 = 纳入每日自动执行）'
                  : '每日任务：默认策略（手动任务默认关闭，可按需开启）'}
              </div>
              <SegmentedControl
                value={taskFilter}
                onChange={setTaskFilter}
                options={[
                  { value: 'all', label: '全部' },
                  { value: 'undone', label: '未完成' },
                  { value: 'failed', label: '失败', badge: account.failedCount || undefined },
                ]}
              />
            </div>

            {/* 分类任务列表 */}
            {categories.map((cat) => {
              const allInCat = tasks.filter((t) => t.category === cat);
              const doneInCat = allInCat.filter((t) => ledgerByKey.get(t.key)?.state === 'DONE').length;
              const items = allInCat.filter((t) => {
                const state = ledgerByKey.get(t.key)?.state;
                if (taskFilter === 'undone') return state !== 'DONE';
                if (taskFilter === 'failed') return state === 'FAILED';
                return true;
              });

              if (items.length === 0) return null;

              return (
                <section key={cat} className="space-y-2">
                  <div className="flex items-center justify-between px-1">
                    <h2 className="aev-section-label !px-0">{cat}</h2>
                    <span className="tabular-nums text-[11px] font-semibold text-[var(--aev-faint)]">
                      {doneInCat}/{allInCat.length} 完成
                    </span>
                  </div>
                  <div className="aev-card divide-y divide-[var(--aev-line)] overflow-hidden">
                    {items.map((task) => {
                      const entry = ledgerByKey.get(task.key);
                      const badge = stateBadge(entry?.state);
                      const BadgeIcon = badge.Icon;
                      const isRunning = runningKey === task.key || runningKey === '__all__';
                      const isExpanded = expandedTask === task.key;
                      const detailText = entry?.detail || '今日尚未执行';
                      const canExpand = detailText.length > 48;

                      return (
                        <div key={task.key} className="px-4 py-3.5 transition-colors hover:bg-[var(--aev-sunken)]/45">
                          <div className="flex flex-wrap items-center justify-between gap-3">
                            <div className="min-w-0 flex-1">
                              <div className="flex flex-wrap items-center gap-2">
                                <span className="text-[14px] font-semibold text-[var(--aev-ink)]">{task.title}</span>
                                <Badge tone={badge.tone} icon={<BadgeIcon className="h-3 w-3" />}>
                                  {badge.label}
                                </Badge>
                                <span className="tabular-nums text-[11px] text-[var(--aev-faint)]">{task.key}</span>
                              </div>
                              <div className="mt-1 flex items-center gap-1.5">
                                <p
                                  className={`text-[12px] text-[var(--aev-muted)] ${
                                    isExpanded ? 'whitespace-pre-wrap break-all' : 'truncate'
                                  }`}
                                >
                                  {detailText}
                                </p>
                                {canExpand && (
                                  <button
                                    type="button"
                                    onClick={() => setExpandedTask(isExpanded ? null : task.key)}
                                    className="inline-flex shrink-0 cursor-pointer items-center gap-0.5 text-[11px] font-medium text-[var(--aev-accent)]"
                                  >
                                    {isExpanded ? (
                                      <>
                                        收起 <ChevronUp className="h-3 w-3" />
                                      </>
                                    ) : (
                                      <>
                                        详情 <ChevronDown className="h-3 w-3" />
                                      </>
                                    )}
                                  </button>
                                )}
                              </div>
                            </div>

                            <div className="flex shrink-0 items-center gap-3">
                              <Switch
                                checked={allowedSet.has(task.key)}
                                onChange={(checked) => onToggleAllow(task.key, checked)}
                                label="每日"
                                title={
                                  allowedSet.has(task.key)
                                    ? '每日自动执行中，点击移出'
                                    : '未纳入每日任务，点击加入'
                                }
                              />

                              <Button
                                variant="secondary"
                                size="sm"
                                icon={<Play className="h-3 w-3 text-[var(--aev-accent)]" />}
                                loading={isRunning}
                                disabled={runningKey !== null}
                                onClick={() => onRunSingle(task.key)}
                              >
                                执行
                              </Button>
                            </div>
                          </div>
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
              <SegmentedControl
                value={remoteFilter}
                onChange={setRemoteFilter}
                options={[
                  { value: 'all', label: '全部', badge: remoteStatus?.length },
                  { value: 'undone', label: '未完成' },
                  { value: 'vip', label: 'VIP 任务' },
                ]}
              />
              <Button variant="secondary" size="sm" icon={<RefreshCw className="h-3.5 w-3.5" />} onClick={onRefreshRemote}>
                刷新 0x9172
              </Button>
            </div>

            {remoteError ? (
              <div className="aev-card p-5 text-[13px] text-[var(--aev-danger)]">
                无法获取 0x9172 远端状态：{remoteError.message}
              </div>
            ) : (
              <div className="aev-card divide-y divide-[var(--aev-line)] overflow-hidden">
                {filteredRemote.length === 0 ? (
                  <div className="p-8 text-center text-[13px] text-[var(--aev-faint)]">暂无匹配任务</div>
                ) : (
                  filteredRemote.map((item) => (
                    <div key={item.id} className="flex items-center justify-between gap-3 px-4 py-3">
                      <div className="min-w-0">
                        <div className="flex items-center gap-2">
                          <span className="truncate text-[14px] font-medium text-[var(--aev-ink)]">
                            {item.title || `任务 #${item.id}`}
                          </span>
                          {item.vipTask && <Badge tone="warning">VIP</Badge>}
                        </div>
                        <div className="tabular-nums mt-0.5 text-[11px] text-[var(--aev-faint)]">
                          ID: {item.id} · status={item.status}
                        </div>
                      </div>
                      <Badge tone={item.done ? 'success' : 'neutral'}>{item.done ? '已完成' : '未完成'}</Badge>
                    </div>
                  ))
                )}
              </div>
            )}
          </div>
        )}

        {tab === 'pet' && <PetPanel uin={account.uin} />}

        {tab === 'activity' && (
          <div className="mx-auto max-w-5xl space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3 px-1">
              <div className="flex items-center gap-2 text-[13px] font-semibold text-[var(--aev-muted)]">
                <Activity className="h-4 w-4" />
                账号近期执行记录
              </div>
              <SegmentedControl
                value={runFilter}
                onChange={setRunFilter}
                options={[
                  { value: 'all', label: '全部', badge: runs.length },
                  { value: 'failed', label: '仅失败' },
                ]}
              />
            </div>

            <div className="aev-card divide-y divide-[var(--aev-line)] overflow-hidden">
              {filteredRuns.length === 0 ? (
                <div className="p-8 text-center text-[13px] text-[var(--aev-faint)]">暂无匹配执行记录</div>
              ) : (
                filteredRuns.map((r) => (
                  <div key={r.id} className="flex flex-wrap items-center justify-between gap-2 px-4 py-3 text-[13px]">
                    <div className="min-w-0 flex-1">
                      <div className="flex items-center gap-2">
                        <span className="font-semibold text-[var(--aev-ink)]">{r.taskKey}</span>
                        <Badge tone={r.ok ? 'success' : r.pending ? 'warning' : 'danger'}>
                          {r.ok ? 'OK' : r.pending ? 'PENDING' : 'FAILED'}
                        </Badge>
                      </div>
                      <div className="mt-0.5 break-all text-[12px] text-[var(--aev-muted)]">{r.detail}</div>
                    </div>
                    <div className="tabular-nums text-right text-[11px] text-[var(--aev-faint)]">
                      <div>{r.durationMs} ms</div>
                      <div>{new Date(r.createdAt).toLocaleTimeString()}</div>
                    </div>
                  </div>
                ))
              )}
            </div>
          </div>
        )}
      </main>
    </div>
  );
}
