import { lazy, Suspense } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ChevronDown,
  Moon,
  MoreHorizontal,
  ShieldAlert,
  Sun,
  Trash2,
  UserRoundCheck,
  Wifi,
  WifiOff,
} from 'lucide-react';
import { api, type AccountDto, type TaskMetaDto } from '../api';
import type { AccountTabKey } from '../hooks/useAppNavigation';
import { queryKeys } from '../lib/queryKeys';
import { QqAvatar } from './QqAvatar';
import { AccountTasksTab } from './account/AccountTasksTab';
import { AccountActivityTab } from './account/AccountActivityTab';
import { Badge } from './ui/Badge';
import { Button } from './ui/Button';
import { DropdownMenu } from './ui/DropdownMenu';
import { PageLayout } from './ui/PageLayout';

const PetPanel = lazy(() => import('./PetPanel').then((m) => ({ default: m.PetPanel })));

export type { AccountTabKey };

interface AccountDetailProps {
  account: AccountDto;
  accountCount: number;
  tab: AccountTabKey;
  theme: 'light' | 'dark';
  onToggleTheme: () => void;
  tasks: TaskMetaDto[];
  runningKey: string | null;
  reconciling: boolean;
  onRunAll: (force: boolean) => void;
  onRunSingle: (taskKey: string) => void;
  onReconcile: () => void;
  onToggleTasks: (uin: string, enabled: boolean) => void;
  onPresence: (uin: string, action: 'online' | 'offline' | 'auto') => void;
  onToggleAllow?: (taskKey: string, enabled: boolean, nextAllowed: string[]) => void;
  onRelogin: (uin: string) => void;
  onDelete: (uin: string) => void;
  onPetDirtyChange: (dirty: boolean) => void;
  onOpenAccountSwitcher: () => void;
}

export function AccountDetail({
  account,
  accountCount,
  tab,
  theme,
  onToggleTheme,
  tasks,
  runningKey,
  reconciling,
  onRunAll,
  onRunSingle,
  onReconcile,
  onToggleTasks,
  onPresence,
  onToggleAllow,
  onRelogin,
  onDelete,
  onPetDirtyChange,
  onOpenAccountSwitcher,
}: AccountDetailProps) {
  const queryClient = useQueryClient();

  const ledgerQuery = useQuery({
    queryKey: queryKeys.ledger(account.uin),
    queryFn: () => api.ledger(account.uin),
    enabled: tab === 'tasks',
    refetchInterval: 12000,
    refetchIntervalInBackground: false,
  });
  const remoteStatusQuery = useQuery({
    queryKey: queryKeys.remoteStatus(account.uin),
    queryFn: () => api.remoteStatus(account.uin),
    enabled: Boolean(account.online && tab === 'tasks'),
    retry: false,
  });
  const allowlistQuery = useQuery({
    queryKey: queryKeys.allowlist(account.uin),
    queryFn: () => api.taskAllowlist(account.uin),
    enabled: tab === 'tasks',
  });
  const runsQuery = useQuery({
    queryKey: queryKeys.runs(account.uin),
    queryFn: () => api.runs(account.uin, 40),
    enabled: tab === 'activity' || tab === 'tasks',
    refetchInterval: 12000,
    refetchIntervalInBackground: false,
  });

  const ledger = ledgerQuery.data ?? [];
  const remoteStatus = remoteStatusQuery.data;
  const remoteError = remoteStatusQuery.error instanceof Error ? remoteStatusQuery.error : null;
  const allowlist = allowlistQuery.data;
  const runs = runsQuery.data ?? [];

  const handleToggleAllow = (taskKey: string, next: boolean) => {
    const current = new Set(allowlist?.allowed ?? tasks.map((t) => t.key));
    if (next) current.add(taskKey);
    else current.delete(taskKey);
    const nextAllowed = [...current];
    if (onToggleAllow) {
      onToggleAllow(taskKey, next, nextAllowed);
    } else {
      void api.setTaskAllowlist(account.uin, nextAllowed).then(() => {
        void queryClient.invalidateQueries({ queryKey: queryKeys.allowlist(account.uin) });
        void queryClient.invalidateQueries({ queryKey: queryKeys.accounts });
      });
    }
  };

  const displayName =
    account.nickname && account.nickname !== account.uin
      ? account.nickname
      : `QQ ${account.uin}`;
  const presence =
    account.presenceMode === 'MANUAL_ONLINE'
      ? 'online'
      : account.presenceMode === 'MANUAL_OFFLINE'
        ? 'offline'
        : 'auto';

  return (
    <PageLayout
      headerClassName="flex items-center justify-between gap-3"
      header={
        <>
          <button
            type="button"
            onClick={onOpenAccountSwitcher}
            aria-label="切换托管账号"
            className="ui-glass-pill flex min-h-[44px] min-w-0 items-center gap-2.5 py-1.5 pr-3.5 pl-1.5 text-left"
          >
            <div className="relative shrink-0">
              <QqAvatar uin={account.uin} nickname={account.nickname} size={34} />
              <span
                className="absolute -right-0.5 -bottom-0.5 h-2.5 w-2.5 rounded-full ring-2 ring-[var(--bg-surface)]"
                style={{
                  backgroundColor: account.verifyReason
                    ? 'var(--tint-orange)'
                    : account.online
                      ? 'var(--tint-green)'
                      : 'var(--label-tertiary)',
                }}
              />
            </div>
            <div className="min-w-0">
              <div className="flex items-center gap-1.5">
                <span className="truncate text-[14px] font-semibold tracking-tight text-[var(--label-primary)]">
                  {displayName}
                </span>
                {account.riskRestricted && (
                  <Badge tone="warning" icon={<ShieldAlert className="h-3 w-3" />}>
                    受限
                  </Badge>
                )}
              </div>
              <p className="truncate text-[12px] text-[var(--label-secondary)]">
                {account.online ? '在线' : '离线'}
                {account.dailyWindow ? ` · ${account.dailyWindow}` : ` · QQ ${account.uin}`}
              </p>
            </div>
            <ChevronDown className="ml-0.5 h-4 w-4 shrink-0 text-[var(--label-tertiary)]" />
            {accountCount > 1 && (
              <span className="tabular-nums hidden rounded-full bg-[var(--bg-sunken)] px-1.5 py-0.5 text-[12px] font-medium text-[var(--label-secondary)] sm:inline">
                {accountCount}
              </span>
            )}
          </button>

          <div className="flex shrink-0 items-center gap-2">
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
            <button
              type="button"
              onClick={onToggleTheme}
              aria-label={theme === 'light' ? '切换深色模式' : '切换浅色模式'}
              title={theme === 'light' ? '切换深色模式' : '切换浅色模式'}
              className="ui-glass-pill inline-flex h-[38px] w-[38px] items-center justify-center text-[var(--label-secondary)] hover:text-[var(--label-primary)]"
            >
              {theme === 'light' ? <Moon className="h-4 w-4" /> : <Sun className="h-4 w-4" />}
            </button>
            <DropdownMenu
              ariaLabel="账号管理"
              trigger={<MoreHorizontal className="h-4 w-4" />}
              triggerClassName="ui-glass-pill inline-flex h-[38px] w-[38px] items-center justify-center text-[var(--label-secondary)] hover:text-[var(--label-primary)]"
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
        </>
      }
    >
      {tab === 'tasks' && (
        <AccountTasksTab
          account={account}
          tasks={tasks}
          ledger={ledger}
          remoteStatus={remoteStatus}
          remoteError={remoteError}
          allowlist={allowlist}
          latestRun={runs[0]}
          runningKey={runningKey}
          reconciling={reconciling}
          onToggleTasks={(enabled) => onToggleTasks(account.uin, enabled)}
          onRunAll={onRunAll}
          onRunSingle={onRunSingle}
          onReconcile={onReconcile}
          onToggleAllow={handleToggleAllow}
          onRefreshRemote={() => {
            void remoteStatusQuery.refetch();
          }}
        />
      )}

      {tab === 'activity' && <AccountActivityTab runs={runs} />}

      {tab === 'pet' && (
        <Suspense
          fallback={
            <div className="ui-surface p-8 text-center text-[13px] text-[var(--label-secondary)]">
              加载宠物托管面板中…
            </div>
          }
        >
          <PetPanel
            uin={account.uin}
            onDirtyChange={onPetDirtyChange}
          />
        </Suspense>
      )}
    </PageLayout>
  );
}
