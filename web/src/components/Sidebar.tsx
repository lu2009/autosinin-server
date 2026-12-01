import { useEffect, useMemo, useState } from 'react';
import {
  AlertTriangle,
  Clock,
  LayoutDashboard,
  Plus,
  Search,
  Server,
  ShieldAlert,
  X,
} from 'lucide-react';
import { AccountDto, HealthDto, SchedulerDto, SignHealthDto } from '../api';
import { ActivityRing } from './ActivityRing';
import { QqAvatar } from './QqAvatar';
import { Button } from './ui/Button';

interface SidebarProps {
  accounts: AccountDto[];
  loading?: boolean;
  viewMode: 'global' | 'account';
  selectedUin: string | null;
  onSelectGlobal: () => void;
  onSelect: (uin: string) => void;
  onAddAccount: () => void;
  health?: HealthDto;
  signHealth?: SignHealthDto;
  mobileOpen?: boolean;
  onCloseMobile?: () => void;
  scheduler?: SchedulerDto;
  onSaveSchedule: (start: string, end: string) => Promise<void>;
}

export function Sidebar({
  accounts,
  loading = false,
  viewMode,
  selectedUin,
  onSelectGlobal,
  onSelect,
  onAddAccount,
  health,
  signHealth,
  mobileOpen = false,
  onCloseMobile,
  scheduler,
  onSaveSchedule,
}: SidebarProps) {
  const signOk = Boolean(signHealth?.configured && signHealth?.healthy);
  const [editingSchedule, setEditingSchedule] = useState(false);
  const [startInput, setStartInput] = useState('09:00');
  const [endInput, setEndInput] = useState('11:00');
  const [savingSchedule, setSavingSchedule] = useState(false);
  const [search, setSearch] = useState('');
  const [filter, setFilter] = useState<'all' | 'issues' | 'online'>('all');

  useEffect(() => {
    if (!scheduler) return;
    setStartInput(scheduler.windowStart);
    setEndInput(scheduler.windowEnd);
  }, [scheduler?.windowStart, scheduler?.windowEnd]);

  const issueCount = useMemo(
    () => accounts.filter((a) => Boolean(a.verifyReason) || a.riskRestricted).length,
    [accounts],
  );

  const filteredAccounts = useMemo(() => {
    const kw = search.trim().toLowerCase();
    return accounts.filter((acc) => {
      if (filter === 'issues' && !acc.verifyReason && !acc.riskRestricted) return false;
      if (filter === 'online' && !acc.online) return false;
      if (!kw) return true;
      return acc.uin.toLowerCase().includes(kw) || (acc.nickname || '').toLowerCase().includes(kw);
    });
  }, [accounts, search, filter]);

  const handleSaveSchedule = async () => {
    setSavingSchedule(true);
    try {
      await onSaveSchedule(startInput, endInput);
      setEditingSchedule(false);
    } finally {
      setSavingSchedule(false);
    }
  };

  const formatNext = (ts?: number) => {
    if (!ts) return '未排期';
    const d = new Date(ts);
    const now = new Date();
    const hh = String(d.getHours()).padStart(2, '0');
    const mm = String(d.getMinutes()).padStart(2, '0');
    return d.toDateString() === now.toDateString()
      ? `今天 ${hh}:${mm}`
      : `${d.getMonth() + 1}月${d.getDate()}日 ${hh}:${mm}`;
  };

  const content = (
    <aside
      className="aev-vibrancy flex h-full w-[276px] flex-col border-r"
      style={{
        backgroundColor: 'var(--aev-sidebar)',
        borderColor: 'var(--aev-line)',
      }}
    >
      {/* Top App Title */}
      <div className="flex items-center justify-between px-4 pt-5 pb-3">
        <div>
          <div className="flex items-center gap-2">
            <span className="h-2.5 w-2.5 rounded-full bg-[var(--aev-accent)]" />
            <span className="text-[17px] font-semibold tracking-tight text-[var(--aev-ink)]">AutoSinin</span>
          </div>
          <div className="mt-0.5 text-[11px] font-medium text-[var(--aev-faint)]">
            {health?.day ?? '加载中'} · {loading && accounts.length === 0 ? '加载中' : `${accounts.length} 个账号`}
          </div>
        </div>
        {onCloseMobile && (
          <button
            type="button"
            onClick={onCloseMobile}
            className="rounded-full bg-[var(--aev-sunken)] p-1.5 text-[var(--aev-muted)] lg:hidden"
            aria-label="关闭侧边栏"
          >
            <X className="h-4 w-4" />
          </button>
        )}
      </div>

      {/* Sign Server Status & Global Overview Entry */}
      <div className="space-y-2 px-3 pb-3">
        <div
          className="flex items-center gap-2 rounded-xl border px-3 py-2 text-[12px]"
          style={{
            backgroundColor: 'var(--aev-sunken)',
            borderColor: 'var(--aev-line)',
          }}
        >
          <span
            className="h-2 w-2 shrink-0 rounded-full"
            style={{ backgroundColor: signOk ? 'var(--aev-success)' : 'var(--aev-danger)' }}
          />
          <Server className="h-3.5 w-3.5 shrink-0 text-[var(--aev-muted)]" />
          <span className="truncate font-medium text-[var(--aev-ink)]">
            {signHealth ? (signOk ? '签名服务正常' : '签名服务离线') : '检测签名服务...'}
          </span>
        </div>

        <button
          type="button"
          onClick={() => {
            onSelectGlobal();
            onCloseMobile?.();
          }}
          className="flex w-full cursor-pointer items-center justify-between rounded-xl px-3 py-2 text-left text-[13px] font-semibold transition-colors"
          style={{
            backgroundColor: viewMode === 'global' ? 'var(--aev-accent-soft)' : 'transparent',
            color: viewMode === 'global' ? 'var(--aev-accent)' : 'var(--aev-ink)',
          }}
        >
          <span className="flex items-center gap-2">
            <LayoutDashboard className="h-4 w-4" />
            控制台总览
          </span>
          {issueCount > 0 && (
            <span
              className="tabular-nums rounded-full px-1.5 py-0.5 text-[10px] font-semibold"
              style={{
                backgroundColor: 'var(--aev-warning-soft)',
                color: 'var(--aev-warning)',
              }}
            >
              {issueCount} 异常
            </span>
          )}
        </button>
      </div>

      {/* Search & Filter */}
      <div className="space-y-2 border-t border-[var(--aev-line)] px-3 pt-3 pb-2">
        <div className="flex items-center justify-between px-1">
          <span className="text-[11px] font-semibold tracking-wider text-[var(--aev-faint)] uppercase">
            托管账号
          </span>
          <div className="flex items-center gap-1 text-[11px]">
            {(
              [
                ['all', '全部'],
                ['online', '在线'],
                ['issues', '异常'],
              ] as const
            ).map(([k, label]) => (
              <button
                key={k}
                type="button"
                onClick={() => setFilter(k)}
                className="cursor-pointer rounded-md px-1.5 py-0.5 font-medium transition-colors"
                style={{
                  backgroundColor: filter === k ? 'var(--aev-accent-soft)' : 'transparent',
                  color: filter === k ? 'var(--aev-accent)' : 'var(--aev-faint)',
                }}
              >
                {label}
              </button>
            ))}
          </div>
        </div>

        {accounts.length > 3 && (
          <div className="relative">
            <Search className="pointer-events-none absolute top-1/2 left-2.5 h-3.5 w-3.5 -translate-y-1/2 text-[var(--aev-faint)]" />
            <input
              type="text"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="搜索 QQ 或昵称..."
              className="aev-input !rounded-xl !py-1.5 !pr-3 !pl-8 !text-[12px]"
            />
          </div>
        )}
      </div>

      {/* Account List */}
      <div className="aev-scroll flex-1 space-y-1 overflow-y-auto px-2.5 pb-3">
        {loading && accounts.length === 0 ? (
          <div aria-hidden="true">
            {[0, 1, 2].map((i) => (
              <div key={i} className="flex items-center gap-3 rounded-xl px-2.5 py-2">
                <div className="h-9 w-9 shrink-0 animate-pulse rounded-full bg-[var(--aev-sunken)]" />
                <div className="flex-1 space-y-1.5">
                  <div
                    className="h-3 animate-pulse rounded bg-[var(--aev-sunken)]"
                    style={{ width: `${58 + i * 9}%` }}
                  />
                  <div className="h-2.5 w-[44%] animate-pulse rounded bg-[var(--aev-sunken)]" />
                </div>
              </div>
            ))}
          </div>
        ) : filteredAccounts.length === 0 ? (
          <div className="mx-1.5 rounded-xl px-3 py-6 text-center text-[12.5px] text-[var(--aev-faint)]">
            {accounts.length === 0 ? '暂无账号，点击下方添加' : '无匹配账号'}
          </div>
        ) : (
          filteredAccounts.map((acc) => {
            const active = viewMode === 'account' && acc.uin === selectedUin;
            return (
              <button
                key={acc.uin}
                type="button"
                onClick={() => {
                  onSelect(acc.uin);
                  onCloseMobile?.();
                }}
                className="flex w-full cursor-pointer items-center gap-3 rounded-xl px-2.5 py-2 text-left transition-colors"
                style={{
                  backgroundColor: active ? 'var(--aev-accent-soft)' : 'transparent',
                  color: active ? 'var(--aev-ink)' : 'var(--aev-ink)',
                }}
              >
                <div className="relative shrink-0">
                  <QqAvatar uin={acc.uin} nickname={acc.nickname} size={36} />
                  <span
                    className="absolute -right-0.5 -bottom-0.5 h-2.5 w-2.5 rounded-full ring-2"
                    style={{
                      backgroundColor: acc.online ? 'var(--aev-success)' : 'var(--aev-faint)',
                      // @ts-expect-error Tailwind ring color var
                      '--tw-ring-color': active ? 'var(--aev-accent-soft)' : 'var(--aev-surface)',
                    }}
                  />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="flex items-center gap-1.5">
                    <span
                      className="truncate text-[13.5px] font-semibold"
                      style={{ color: active ? 'var(--aev-accent)' : 'var(--aev-ink)' }}
                    >
                      {acc.nickname && acc.nickname !== acc.uin ? acc.nickname : acc.uin}
                    </span>
                    {acc.riskRestricted && (
                      <ShieldAlert className="h-3.5 w-3.5 shrink-0 text-[var(--aev-danger)]" />
                    )}
                    {acc.verifyReason && (
                      <span title={acc.verifyReason} className="shrink-0">
                        <AlertTriangle className="h-3.5 w-3.5 text-[var(--aev-warning)]" />
                      </span>
                    )}
                  </div>
                  <div className="tabular-nums truncate text-[11px] text-[var(--aev-muted)]">
                    {acc.uin} · {acc.verifyReason ? '需人工验证' : acc.online ? '在线' : '离线'}
                  </div>
                </div>
                <div className="flex shrink-0 items-center gap-1.5">
                  <span className="tabular-nums text-[11px] font-semibold text-[var(--aev-muted)]">
                    {acc.doneCount}/{acc.totalCount}
                  </span>
                  <ActivityRing
                    done={acc.doneCount}
                    total={acc.totalCount}
                    size={20}
                    strokeWidth={2.5}
                    color={active ? 'var(--aev-accent)' : 'var(--aev-success)'}
                  />
                </div>
              </button>
            );
          })
        )}
      </div>

      {/* Daily Schedule */}
      <div className="border-t border-[var(--aev-line)] px-3 py-3">
        <div className="flex items-center justify-between">
          <span className="flex items-center gap-1 text-[11px] font-semibold text-[var(--aev-muted)]">
            <Clock className="h-3 w-3" />
            每日调度
          </span>
          <button
            type="button"
            onClick={() => setEditingSchedule((v) => !v)}
            className="cursor-pointer text-[11px] font-semibold text-[var(--aev-accent)]"
          >
            {editingSchedule ? '取消' : '设置'}
          </button>
        </div>
        {editingSchedule ? (
          <div className="mt-2 space-y-2">
            <div className="flex items-center gap-1.5">
              <input
                type="time"
                value={startInput}
                onChange={(e) => setStartInput(e.target.value)}
                className="aev-input !rounded-lg !px-2 !py-1 !text-[12px]"
              />
              <span className="text-[11px] text-[var(--aev-faint)]">–</span>
              <input
                type="time"
                value={endInput}
                onChange={(e) => setEndInput(e.target.value)}
                className="aev-input !rounded-lg !px-2 !py-1 !text-[12px]"
              />
            </div>
            <Button
              variant="primary"
              size="sm"
              loading={savingSchedule}
              onClick={handleSaveSchedule}
              className="w-full"
            >
              {savingSchedule ? '保存中…' : '保存窗口'}
            </Button>
            <div className="text-[10px] text-[var(--aev-faint)]">区间内随机选取一个时刻执行</div>
          </div>
        ) : (
          <div className="mt-1.5 flex items-baseline justify-between">
            <span className="tabular-nums text-[13px] font-semibold text-[var(--aev-ink)]">
              {scheduler?.windowStart ?? '--:--'} – {scheduler?.windowEnd ?? '--:--'}
            </span>
            <span className="text-[11px] text-[var(--aev-faint)]">{formatNext(scheduler?.nextRunAt)}</span>
          </div>
        )}
      </div>

      {/* Bottom Action */}
      <div className="border-t border-[var(--aev-line)] p-3">
        <Button
          variant="primary"
          size="md"
          icon={<Plus className="h-4 w-4" />}
          onClick={onAddAccount}
          className="w-full !rounded-xl"
        >
          添加 / 登录账号
        </Button>
      </div>
    </aside>
  );

  return (
    <>
      <div className="hidden h-full lg:block">{content}</div>
      {mobileOpen && (
        <div className="fixed inset-0 z-40 flex lg:hidden">
          <div className="fixed inset-0 bg-black/35 backdrop-blur-xs" onClick={onCloseMobile} />
          <div className="relative z-10 h-full">{content}</div>
        </div>
      )}
    </>
  );
}
