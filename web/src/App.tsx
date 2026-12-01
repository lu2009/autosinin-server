import { useCallback, useEffect, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Plus, Smartphone } from 'lucide-react';
import { api } from './api';
import { Sidebar } from './components/Sidebar';
import { AccountDetail, AccountTabKey } from './components/AccountDetail';
import { DetailSkeleton } from './components/DetailSkeleton';
import { GlobalOverview } from './components/GlobalOverview';
import { LoginSheet } from './components/LoginSheet';
import { Button } from './components/ui/Button';
import { CommandPalette } from './components/ui/CommandPalette';
import { ConfirmDialog } from './components/ui/ConfirmDialog';
import { ToastContainer, ToastItem, ToastTone } from './components/ui/ToastContainer';

type ThemeMode = 'light' | 'dark';

function readInitialTheme(): ThemeMode {
  const saved = localStorage.getItem('autosinin-theme');
  if (saved === 'light' || saved === 'dark') return saved;
  return window.matchMedia?.('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
}

function readInitialNav(): {
  viewMode: 'global' | 'account';
  uin: string | null;
  tab: AccountTabKey;
} {
  const params = new URLSearchParams(window.location.search);
  const view = params.get('view') === 'account' || params.has('uin') ? 'account' : 'global';
  const uin = params.get('uin');
  const rawTab = params.get('tab');
  const tab: AccountTabKey =
    rawTab === 'pet' || rawTab === 'activity' ? rawTab : 'tasks';
  return { viewMode: view, uin, tab };
}

export default function App() {
  const queryClient = useQueryClient();
  const initial = readInitialNav();
  const [theme, setTheme] = useState<ThemeMode>(readInitialTheme);
  const [viewMode, setViewMode] = useState<'global' | 'account'>(initial.viewMode);
  const [selectedUin, setSelectedUin] = useState<string | null>(initial.uin);
  const [activeTab, setActiveTab] = useState<AccountTabKey>(initial.tab);
  const [loginOpen, setLoginOpen] = useState(false);
  const [loginInitialUin, setLoginInitialUin] = useState('');
  const [mobileSidebarOpen, setMobileSidebarOpen] = useState(false);
  const [paletteOpen, setPaletteOpen] = useState(false);
  const [petDirty, setPetDirty] = useState(false);
  const [runningKey, setRunningKey] = useState<string | null>(null);
  const [reconciling, setReconciling] = useState(false);
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const [confirmState, setConfirmState] = useState<{
    open: boolean;
    title: string;
    description: string;
    confirmText?: string;
    danger?: boolean;
    onConfirm: () => void;
  }>({ open: false, title: '', description: '', onConfirm: () => {} });

  // Sync light/dark theme to root element
  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    localStorage.setItem('autosinin-theme', theme);
  }, [theme]);

  // Global Cmd+K / Ctrl+K shortcut for quick switching
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        setPaletteOpen((prev) => !prev);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, []);

  const showToast = useCallback((message: string, tone: ToastTone = 'info') => {
    const id = Date.now() + Math.floor(Math.random() * 1000);
    setToasts((prev) => [...prev.slice(-3), { id, message, tone }]);
    setTimeout(() => {
      setToasts((prev) => prev.filter((t) => t.id !== id));
    }, 3400);
  }, []);

  const healthQuery = useQuery({ queryKey: ['health'], queryFn: api.health, refetchInterval: 30000 });
  const signHealthQuery = useQuery({ queryKey: ['signHealth'], queryFn: api.signHealth, refetchInterval: 30000 });
  const tasksQuery = useQuery({ queryKey: ['tasks'], queryFn: api.tasks });
  const accountsQuery = useQuery({ queryKey: ['accounts'], queryFn: api.accounts, refetchInterval: 10000 });
  const schedulerQuery = useQuery({
    queryKey: ['scheduler'],
    queryFn: api.scheduler,
    refetchInterval: 30000,
  });

  const accounts = accountsQuery.data ?? [];
  const accountsLoading = accountsQuery.isPending;

  useEffect(() => {
    if (!selectedUin && accounts.length > 0) {
      setSelectedUin(accounts[0].uin);
    } else if (selectedUin && accounts.length > 0 && !accounts.some((a) => a.uin === selectedUin)) {
      setSelectedUin(accounts[0].uin);
    }
  }, [accounts, selectedUin]);

  const activeAccount = accounts.find((a) => a.uin === selectedUin) ?? accounts[0] ?? null;

  useEffect(() => {
    const params = new URLSearchParams(window.location.search);
    if (viewMode === 'global') {
      params.set('view', 'global');
      params.delete('uin');
      params.delete('tab');
    } else {
      params.delete('view');
      if (activeAccount?.uin) params.set('uin', activeAccount.uin);
      params.set('tab', activeTab);
    }
    const qs = params.toString();
    const nextUrl = qs ? `${window.location.pathname}?${qs}` : window.location.pathname;
    window.history.replaceState(null, '', nextUrl);
  }, [viewMode, activeAccount?.uin, activeTab]);

  const isAccountView = viewMode === 'account';

  const ledgerQuery = useQuery({
    queryKey: ['ledger', selectedUin],
    queryFn: () => api.ledger(selectedUin!),
    enabled: Boolean(selectedUin && isAccountView && activeTab === 'tasks'),
    refetchInterval: 12000,
  });

  const remoteStatusQuery = useQuery({
    queryKey: ['remoteStatus', selectedUin],
    queryFn: () => api.remoteStatus(selectedUin!),
    enabled: Boolean(selectedUin && activeAccount?.online && isAccountView && activeTab === 'tasks'),
    retry: false,
  });

  const allowlistQuery = useQuery({
    queryKey: ['allowlist', selectedUin],
    queryFn: () => api.taskAllowlist(selectedUin!),
    enabled: Boolean(selectedUin && isAccountView && activeTab === 'tasks'),
  });

  const runsQuery = useQuery({
    queryKey: ['runs', selectedUin],
    queryFn: () => api.runs(selectedUin!, 40),
    enabled: Boolean(selectedUin && isAccountView && activeTab === 'activity'),
    refetchInterval: 12000,
  });

  const logsQuery = useQuery({
    queryKey: ['logs'],
    queryFn: () => api.logs(150),
    enabled: viewMode === 'global',
    refetchInterval: 10000,
  });

  const refreshAccountData = async (uin: string) => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ['accounts'] }),
      queryClient.invalidateQueries({ queryKey: ['ledger', uin] }),
      queryClient.invalidateQueries({ queryKey: ['runs', uin] }),
      queryClient.invalidateQueries({ queryKey: ['logs'] }),
    ]);
  };

  const guardPetUnsaved = (proceed: () => void) => {
    const legacyDirty = Boolean((window as unknown as { __petDirty?: boolean }).__petDirty);
    if (petDirty || legacyDirty) {
      setConfirmState({
        open: true,
        title: '有未保存的宠物策略',
        description: '当前账号有未保存的宠物托管修改，切换页面将放弃这些改动，确认继续吗？',
        confirmText: '放弃并切换',
        danger: true,
        onConfirm: () => {
          setConfirmState((s) => ({ ...s, open: false }));
          setPetDirty(false);
          (window as unknown as { __petDirty?: boolean }).__petDirty = false;
          proceed();
        },
      });
      return;
    }
    proceed();
  };

  const handleSaveSchedule = async (start: string, end: string) => {
    await api.setSchedule(start, end);
    await schedulerQuery.refetch();
    showToast(`自动运行窗口已更新为 ${start} – ${end}`, 'success');
  };

  const handleRunAll = async (force: boolean) => {
    if (!selectedUin) return;
    setRunningKey('__all__');
    try {
      const res = await api.runTasks(selectedUin, [], force);
      showToast(res.message, 'success');
      await refreshAccountData(selectedUin);
    } catch (err) {
      showToast(err instanceof Error ? err.message : '执行失败', 'error');
    } finally {
      setRunningKey(null);
    }
  };

  const handleRunSingle = async (taskKey: string) => {
    if (!selectedUin) return;
    setRunningKey(taskKey);
    try {
      const res = await api.runTasks(selectedUin, [taskKey], true);
      showToast(res.message, 'success');
      await refreshAccountData(selectedUin);
    } catch (err) {
      showToast(err instanceof Error ? err.message : '执行失败', 'error');
    } finally {
      setRunningKey(null);
    }
  };

  const handleReconcile = async () => {
    if (!selectedUin) return;
    setReconciling(true);
    try {
      const promoted = await api.reconcile(selectedUin);
      showToast(`远端对账完成，转正 ${promoted.length} 项`, 'success');
      await Promise.all([refreshAccountData(selectedUin), remoteStatusQuery.refetch()]);
    } catch (err) {
      showToast(err instanceof Error ? err.message : '对账失败', 'error');
    } finally {
      setReconciling(false);
    }
  };

  const handleToggleTasks = async (uin: string, enabled: boolean) => {
    try {
      await api.setTasksEnabled(uin, enabled);
      showToast(enabled ? '已开启每日任务' : '已暂停每日任务', 'success');
      await queryClient.invalidateQueries({ queryKey: ['accounts'] });
    } catch (err) {
      showToast(err instanceof Error ? err.message : '切换失败', 'error');
    }
  };

  const handlePresence = async (uin: string, action: 'online' | 'offline' | 'auto') => {
    try {
      const res = await api.setPresence(uin, action);
      showToast(res.message, 'success');
      await refreshAccountData(uin);
    } catch (err) {
      showToast(err instanceof Error ? err.message : '切换在线状态失败', 'error');
    }
  };

  const handleToggleAllow = async (taskKey: string, enabled: boolean) => {
    if (!selectedUin) return;
    const current = new Set(allowlistQuery.data?.allowed ?? (tasksQuery.data ?? []).map((t) => t.key));
    if (enabled) current.add(taskKey);
    else current.delete(taskKey);
    try {
      await api.setTaskAllowlist(selectedUin, Array.from(current));
      await queryClient.invalidateQueries({ queryKey: ['allowlist', selectedUin] });
      await queryClient.invalidateQueries({ queryKey: ['accounts'] });
      showToast(enabled ? '已加入每日计划' : '已从每日计划移除', 'success');
    } catch (err) {
      showToast(err instanceof Error ? err.message : '保存失败', 'error');
    }
  };

  const handleDelete = (uin: string) => {
    setConfirmState({
      open: true,
      title: `移除账号 ${uin}`,
      description: '移除后将停止该账号的定时任务与宠物托管，本地会话文件也将失效。',
      confirmText: '确认移除',
      danger: true,
      onConfirm: async () => {
        setConfirmState((s) => ({ ...s, open: false }));
        try {
          await api.deleteAccount(uin);
          showToast(`已移除账号 ${uin}`, 'success');
          await queryClient.invalidateQueries({ queryKey: ['accounts'] });
        } catch (err) {
          showToast(err instanceof Error ? err.message : '删除失败', 'error');
        }
      },
    });
  };

  return (
    <div className="ui-shell">
      <Sidebar
        accounts={accounts}
        scheduler={schedulerQuery.data}
        onSaveSchedule={handleSaveSchedule}
        loading={accountsLoading}
        viewMode={viewMode}
        selectedUin={selectedUin ?? activeAccount?.uin ?? null}
        theme={theme}
        onToggleTheme={() => setTheme((t) => (t === 'light' ? 'dark' : 'light'))}
        onOpenCommandPalette={() => setPaletteOpen(true)}
        onSelectGlobal={() => {
          if (viewMode === 'global') return;
          guardPetUnsaved(() => setViewMode('global'));
        }}
        onSelect={(uin) => {
          if (viewMode === 'account' && uin === selectedUin) return;
          guardPetUnsaved(() => {
            setSelectedUin(uin);
            setViewMode('account');
          });
        }}
        onAddAccount={() => {
          setLoginInitialUin('');
          setLoginOpen(true);
        }}
        health={healthQuery.data}
        signHealth={signHealthQuery.data}
        mobileOpen={mobileSidebarOpen}
        onCloseMobile={() => setMobileSidebarOpen(false)}
      />

      {viewMode === 'global' ? (
        <GlobalOverview
          accounts={accounts}
          health={healthQuery.data}
          signHealth={signHealthQuery.data}
          scheduler={schedulerQuery.data}
          logs={logsQuery.data ?? []}
          onSaveSchedule={handleSaveSchedule}
          onSelectAccount={(uin) => {
            setSelectedUin(uin);
            setViewMode('account');
          }}
          onRelogin={(uin) => {
            setLoginInitialUin(uin);
            setLoginOpen(true);
          }}
          onRunAccount={async (uin) => {
            try {
              const res = await api.runTasks(uin, [], false);
              showToast(`${uin}: ${res.message}`, 'success');
              await refreshAccountData(uin);
            } catch (err) {
              showToast(err instanceof Error ? err.message : '执行失败', 'error');
            }
          }}
          onAddAccount={() => {
            setLoginInitialUin('');
            setLoginOpen(true);
          }}
          onOpenMobileSidebar={() => setMobileSidebarOpen(true)}
        />
      ) : accountsLoading ? (
        <DetailSkeleton />
      ) : activeAccount ? (
        <AccountDetail
          account={activeAccount}
          tab={activeTab}
          onTabChange={(nextTab) => {
            if (nextTab === activeTab) return;
            guardPetUnsaved(() => setActiveTab(nextTab));
          }}
          tasks={tasksQuery.data ?? []}
          ledger={ledgerQuery.data ?? []}
          remoteStatus={remoteStatusQuery.data}
          remoteError={remoteStatusQuery.error instanceof Error ? remoteStatusQuery.error : null}
          runs={runsQuery.data ?? []}
          runningKey={runningKey}
          reconciling={reconciling}
          onRunAll={handleRunAll}
          onRunSingle={handleRunSingle}
          onReconcile={handleReconcile}
          onToggleTasks={handleToggleTasks}
          onPresence={handlePresence}
          allowlist={allowlistQuery.data}
          onToggleAllow={handleToggleAllow}
          onRelogin={(uin) => {
            setLoginInitialUin(uin);
            setLoginOpen(true);
          }}
          onDelete={handleDelete}
          onRefreshRemote={() => remoteStatusQuery.refetch()}
          onPetDirtyChange={setPetDirty}
          onOpenMobileSidebar={() => setMobileSidebarOpen(true)}
        />
      ) : (
        <div className="flex flex-1 flex-col items-center justify-center p-8 text-center">
          <div className="mb-4 flex h-14 w-14 items-center justify-center rounded-2xl border border-[var(--line-subtle)] bg-[var(--bg-surface)]">
            <Smartphone className="h-7 w-7 text-[var(--tint-blue)]" />
          </div>
          <h2 className="text-[19px] font-semibold tracking-tight text-[var(--label-primary)]">
            欢迎使用 AutoSinin
          </h2>
          <p className="mt-1.5 max-w-sm text-[13px] text-[var(--label-secondary)]">
            添加一个 QQ 账号即可开始自动执行每日任务、同步远端状态与宠物托管。
          </p>
          <Button
            variant="primary"
            size="md"
            icon={<Plus className="h-4 w-4" />}
            onClick={() => {
              setLoginInitialUin('');
              setLoginOpen(true);
            }}
            className="mt-5"
          >
            添加账号
          </Button>
        </div>
      )}

      <LoginSheet
        open={loginOpen}
        initialUin={loginInitialUin}
        onClose={() => setLoginOpen(false)}
        onSuccess={(uin) => {
          setSelectedUin(uin);
          setViewMode('account');
          queryClient.invalidateQueries({ queryKey: ['accounts'] });
          showToast(`账号 ${uin} 已上线`, 'success');
        }}
      />

      <CommandPalette
        open={paletteOpen}
        accounts={accounts}
        onClose={() => setPaletteOpen(false)}
        onSelectGlobal={() => guardPetUnsaved(() => setViewMode('global'))}
        onSelectAccount={(uin) =>
          guardPetUnsaved(() => {
            setSelectedUin(uin);
            setViewMode('account');
          })
        }
        onAddAccount={() => {
          setLoginInitialUin('');
          setLoginOpen(true);
        }}
      />

      <ConfirmDialog
        open={confirmState.open}
        title={confirmState.title}
        description={confirmState.description}
        confirmText={confirmState.confirmText}
        danger={confirmState.danger}
        onConfirm={confirmState.onConfirm}
        onCancel={() => setConfirmState((s) => ({ ...s, open: false }))}
      />

      <ToastContainer
        items={toasts}
        onDismiss={(id) => setToasts((prev) => prev.filter((t) => t.id !== id))}
      />
    </div>
  );
}
