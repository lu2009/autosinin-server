import { useEffect, useMemo, useState } from 'react';
import {
  AlertCircle,
  CalendarClock,
  ChevronRight,
  LayoutGrid,
  Moon,
  Plus,
  Search,
  Sun,
  X,
} from 'lucide-react';
import { AccountDto, HealthDto, SchedulerDto, SignHealthDto } from '../api';
import { QqAvatar } from './QqAvatar';
import { Button } from './ui/Button';

interface SidebarProps {
  accounts: AccountDto[];
  loading?: boolean;
  viewMode: 'global' | 'account';
  selectedUin: string | null;
  theme: 'light' | 'dark';
  onToggleTheme: () => void;
  onOpenCommandPalette: () => void;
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
  theme,
  onToggleTheme,
  onOpenCommandPalette,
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
  const [search, setSearch] = useState('');
  const [scheduleOpen, setScheduleOpen] = useState(false);
  const [start, setStart] = useState(scheduler?.windowStart ?? '09:00');
  const [end, setEnd] = useState(scheduler?.windowEnd ?? '11:00');
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (!scheduler) return;
    setStart(scheduler.windowStart);
    setEnd(scheduler.windowEnd);
  }, [scheduler?.windowStart, scheduler?.windowEnd]);

  const visibleAccounts = useMemo(() => {
    const term = search.trim().toLowerCase();
    return accounts.filter(
      (account) =>
        !term ||
        account.uin.includes(term) ||
        account.nickname.toLowerCase().includes(term),
    );
  }, [accounts, search]);

  const issues = accounts.filter((a) => a.verifyReason || a.riskRestricted).length;
  const signOk = Boolean(signHealth?.configured && signHealth?.healthy);

  const sidebarBody = (
    <aside className="ui-vibrancy flex h-full w-full flex-col overflow-hidden border-r border-[var(--line-subtle)]">
      {/* Brand & Quick Actions */}
      <div className="flex items-center justify-between gap-2 px-4 pt-4 pb-3">
        <div className="flex min-w-0 items-center gap-2.5">
          <div className="grid h-8 w-8 shrink-0 place-items-center rounded-[10px] bg-[var(--tint-blue)] text-[14px] font-bold text-white shadow-xs">
            A
          </div>
          <div className="min-w-0">
            <div className="truncate text-[14px] font-semibold tracking-tight text-[var(--label-primary)]">
              AutoSinin
            </div>
            <div className="truncate text-[12px] text-[var(--label-secondary)]">
              {health?.day ?? '任务控制台'}
            </div>
          </div>
        </div>
        <div className="flex items-center gap-1">
          <button
            type="button"
            onClick={onToggleTheme}
            title={theme === 'light' ? '切换深色模式' : '切换浅色模式'}
            aria-label={theme === 'light' ? '切换深色模式' : '切换浅色模式'}
            className="grid h-8 w-8 place-items-center rounded-[8px] text-[var(--label-secondary)] transition-colors hover:bg-[var(--bg-hover)] hover:text-[var(--label-primary)]"
          >
            {theme === 'light' ? <Moon className="h-4 w-4" /> : <Sun className="h-4 w-4" />}
          </button>
          <button
            type="button"
            onClick={onAddAccount}
            title="添加账号"
            aria-label="添加账号"
            className="grid h-8 w-8 place-items-center rounded-[8px] bg-[var(--tint-blue-soft)] text-[var(--tint-blue)] transition-colors hover:bg-[var(--tint-blue)] hover:text-white"
          >
            <Plus className="h-4 w-4" />
          </button>
          <button
            type="button"
            onClick={onCloseMobile}
            aria-label="关闭导航"
            className="grid h-8 w-8 place-items-center rounded-[8px] text-[var(--label-secondary)] hover:bg-[var(--bg-hover)] md:hidden"
          >
            <X className="h-4 w-4" />
          </button>
        </div>
      </div>

      {/* Quick Search / Cmd+K */}
      <div className="px-3 pb-3">
        {accounts.length > 4 ? (
          <label className="flex h-8 items-center gap-2 rounded-[9px] bg-[var(--bg-sunken)] px-2.5 text-[var(--label-tertiary)]">
            <Search className="h-3.5 w-3.5 shrink-0" />
            <input
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="筛选账号…"
              className="w-full border-0 bg-transparent text-[12px] text-[var(--label-primary)] outline-none placeholder:text-[var(--label-tertiary)]"
            />
          </label>
        ) : (
          <button
            type="button"
            onClick={onOpenCommandPalette}
            className="flex h-8 w-full items-center gap-2 rounded-[9px] bg-[var(--bg-sunken)] px-2.5 text-[12px] text-[var(--label-tertiary)] transition-colors hover:text-[var(--label-secondary)]"
          >
            <Search className="h-3.5 w-3.5 shrink-0" />
            <span className="flex-1 text-left">快速跳转</span>
            <kbd className="rounded bg-[var(--bg-surface)] px-1.5 py-0.5 text-[12px] font-medium text-[var(--label-secondary)]">
              ⌘K
            </kbd>
          </button>
        )}
      </div>

      {/* Primary Navigation */}
      <nav className="aev-scroll flex-1 overflow-y-auto px-3 pb-3" aria-label="主导航">
        <button
          type="button"
          onClick={() => {
            onSelectGlobal();
            onCloseMobile?.();
          }}
          className={`flex w-full items-center gap-2.5 rounded-[10px] px-2.5 py-2 text-[13px] font-medium transition-colors ${
            viewMode === 'global'
              ? 'bg-[var(--tint-blue-soft)] text-[var(--tint-blue)]'
              : 'text-[var(--label-primary)] hover:bg-[var(--bg-hover)]'
          }`}
        >
          <LayoutGrid className="h-4 w-4 shrink-0" />
          <span className="flex-1 text-left">运行概览</span>
          {issues > 0 && (
            <span className="tabular-nums rounded-full bg-[var(--tint-orange-soft)] px-2 py-0.5 text-[12px] font-semibold text-[var(--tint-orange-text)]">
              {issues}
            </span>
          )}
        </button>

        <div className="mt-5 mb-1.5 flex items-center justify-between px-2.5">
          <span className="text-[12px] font-semibold text-[var(--label-tertiary)]">托管账号</span>
          <span className="tabular-nums text-[12px] text-[var(--label-tertiary)]">
            {accounts.length}
          </span>
        </div>

        <div className="space-y-0.5">
          {loading && accounts.length === 0 ? (
            <p className="px-2.5 py-4 text-[12px] text-[var(--label-tertiary)]">读取账号中…</p>
          ) : visibleAccounts.length > 0 ? (
            visibleAccounts.map((account) => {
              const selected = viewMode === 'account' && selectedUin === account.uin;
              const name =
                account.nickname && account.nickname !== account.uin
                  ? account.nickname
                  : account.uin;
              return (
                <button
                  key={account.uin}
                  type="button"
                  onClick={() => {
                    onSelect(account.uin);
                    onCloseMobile?.();
                  }}
                  aria-current={selected ? 'page' : undefined}
                  className={`flex w-full items-center gap-2.5 rounded-[10px] px-2.5 py-2 text-left transition-colors ${
                    selected
                      ? 'bg-[var(--tint-blue-soft)] text-[var(--tint-blue)]'
                      : 'text-[var(--label-primary)] hover:bg-[var(--bg-hover)]'
                  }`}
                >
                  <QqAvatar uin={account.uin} nickname={account.nickname} size={32} />
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-[13px] font-medium">{name}</span>
                    <span className="mt-0.5 flex items-center gap-1.5 text-[12px] text-[var(--label-secondary)]">
                      <span
                        className="h-1.5 w-1.5 shrink-0 rounded-full"
                        style={{
                          backgroundColor: account.verifyReason
                            ? 'var(--tint-orange)'
                            : account.online
                              ? 'var(--tint-green)'
                              : 'var(--label-tertiary)',
                        }}
                      />
                      <span className="truncate">
                        {account.verifyReason ? '需重新登录' : account.online ? '在线' : '离线'}
                      </span>
                      <span className="tabular-nums">
                        · {account.doneCount}/{account.totalCount}
                      </span>
                    </span>
                  </span>
                  {account.riskRestricted && (
                    <AlertCircle className="h-3.5 w-3.5 shrink-0 text-[var(--tint-orange)]" />
                  )}
                </button>
              );
            })
          ) : (
            <p className="px-2.5 py-6 text-center text-[12px] text-[var(--label-tertiary)]">
              {accounts.length ? '无匹配账号' : '点击右上角 + 添加账号'}
            </p>
          )}
        </div>
      </nav>

      {/* Compact Footer */}
      <div className="border-t border-[var(--line-subtle)] p-3 space-y-2">
        <button
          type="button"
          onClick={() => setScheduleOpen((v) => !v)}
          aria-expanded={scheduleOpen}
          className="flex w-full items-center gap-2.5 rounded-[10px] px-2 py-1.5 text-left transition-colors hover:bg-[var(--bg-hover)]"
        >
          <CalendarClock className="h-4 w-4 shrink-0 text-[var(--tint-blue)]" />
          <span className="min-w-0 flex-1">
            <span className="block text-[12px] font-medium text-[var(--label-primary)]">
              运行窗口
            </span>
            <span className="tabular-nums block text-[12px] text-[var(--label-secondary)]">
              {scheduler ? `${scheduler.windowStart} – ${scheduler.windowEnd}` : '读取中…'}
            </span>
          </span>
          <ChevronRight
            className={`h-3.5 w-3.5 text-[var(--label-tertiary)] transition-transform ${
              scheduleOpen ? 'rotate-90' : ''
            }`}
          />
        </button>

        {scheduleOpen && (
          <form
            className="grid grid-cols-2 gap-2 rounded-[12px] border border-[var(--line-subtle)] bg-[var(--bg-surface)] p-2.5"
            onSubmit={async (e) => {
              e.preventDefault();
              setSaving(true);
              try {
                await onSaveSchedule(start, end);
                setScheduleOpen(false);
              } finally {
                setSaving(false);
              }
            }}
          >
            <label className="text-[12px] text-[var(--label-secondary)]">
              开始
              <input
                type="time"
                value={start}
                onChange={(e) => setStart(e.target.value)}
                className="aev-input mt-1 !px-2 !py-1 !text-[12px]"
              />
            </label>
            <label className="text-[12px] text-[var(--label-secondary)]">
              结束
              <input
                type="time"
                value={end}
                onChange={(e) => setEnd(e.target.value)}
                className="aev-input mt-1 !px-2 !py-1 !text-[12px]"
              />
            </label>
            <Button
              type="submit"
              variant="primary"
              size="sm"
              loading={saving}
              className="col-span-2 w-full"
            >
              保存窗口
            </Button>
          </form>
        )}

        <div className="flex items-center justify-between gap-2 px-2 pt-0.5 text-[12px] text-[var(--label-secondary)]">
          <span className="flex items-center gap-1.5 truncate">
            <span
              className="h-1.5 w-1.5 shrink-0 rounded-full"
              style={{
                backgroundColor: health?.ok ? 'var(--tint-green)' : 'var(--tint-red)',
              }}
            />
            {health?.ok ? '服务正常' : '连接异常'}
          </span>
          <span
            className="flex items-center gap-1.5 shrink-0"
            title={signOk ? '签名服务正常' : '签名服务未就绪'}
          >
            <span
              className="h-1.5 w-1.5 rounded-full"
              style={{
                backgroundColor: signOk ? 'var(--tint-green)' : 'var(--tint-orange)',
              }}
            />
            签名{signOk ? '就绪' : '待检'}
          </span>
        </div>
      </div>
    </aside>
  );

  return (
    <>
      {mobileOpen && (
        <button
          type="button"
          className="fixed inset-0 z-40 animate-backdrop-in bg-black/30 md:hidden"
          onClick={onCloseMobile}
          aria-label="关闭导航"
        />
      )}
      <div
        className={`fixed inset-y-0 left-0 z-50 w-[252px] shrink-0 transition-transform duration-200 ease-out md:static md:z-20 md:translate-x-0 ${
          mobileOpen ? 'translate-x-0' : '-translate-x-full'
        }`}
      >
        {sidebarBody}
      </div>
    </>
  );
}
