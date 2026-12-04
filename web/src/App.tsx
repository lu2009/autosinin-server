import { useCallback, useEffect, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Plus, Smartphone } from 'lucide-react';
import { api } from './api';
import { queryKeys } from './lib/queryKeys';
import { useAccountActions, type ConfirmDialogRequest } from './hooks/useAccountActions';
import { useTheme } from './hooks/useTheme';
import { useToast } from './hooks/useToast';
import { Sidebar } from './components/Sidebar';
import { AccountDetail, AccountTabKey } from './components/AccountDetail';
import { DetailSkeleton } from './components/DetailSkeleton';
import { GlobalOverview } from './components/GlobalOverview';
import { LoginSheet } from './components/LoginSheet';
import { Button } from './components/ui/Button';
import { CommandPalette } from './components/ui/CommandPalette';
import { ConfirmDialog } from './components/ui/ConfirmDialog';

interface ConfirmState extends ConfirmDialogRequest {
  open: boolean;
}

const INITIAL_CONFIRM: ConfirmState = {
  open: false,
  title: '',
  description: '',
  onConfirm: () => {},
};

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
  const showToast = useToast();
  const { theme, toggleTheme } = useTheme();
  const initial = readInitialNav();
  const [viewMode, setViewMode] = useState<'global' | 'account'>(initial.viewMode);
  const [selectedUin, setSelectedUin] = useState<string | null>(initial.uin);
  const [activeTab, setActiveTab] = useState<AccountTabKey>(initial.tab);
  const [loginOpen, setLoginOpen] = useState(false);
  const [loginInitialUin, setLoginInitialUin] = useState('');
  const [mobileSidebarOpen, setMobileSidebarOpen] = useState(false);
  const [paletteOpen, setPaletteOpen] = useState(false);
  const [petDirty, setPetDirty] = useState(false);
  const [confirmState, setConfirmState] = useState<ConfirmState>(INITIAL_CONFIRM);

  const openConfirm = useCallback((req: ConfirmDialogRequest) => {
    setConfirmState({
      ...req,
      open: true,
      onConfirm: () => {
        setConfirmState((prev) => ({ ...prev, open: false }));
        void req.onConfirm();
      },
    });
  }, []);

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

  const healthQuery = useQuery({
    queryKey: queryKeys.health,
    queryFn: api.health,
    refetchInterval: 30000,
    refetchIntervalInBackground: false,
  });
  const signHealthQuery = useQuery({
    queryKey: queryKeys.signHealth,
    queryFn: api.signHealth,
    refetchInterval: 30000,
    refetchIntervalInBackground: false,
  });
  const tasksQuery = useQuery({
    queryKey: queryKeys.tasks,
    queryFn: api.tasks,
    staleTime: Infinity,
  });
  const accountsQuery = useQuery({
    queryKey: queryKeys.accounts,
    queryFn: api.accounts,
    refetchInterval: 10000,
    refetchIntervalInBackground: false,
  });
  const schedulerQuery = useQuery({
    queryKey: queryKeys.scheduler,
    queryFn: api.scheduler,
    refetchInterval: 30000,
    refetchIntervalInBackground: false,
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

  const {
    runningKey,
    reconciling,
    handleSaveSchedule,
    handleRunAccount,
    handleRunAll,
    handleRunSingle,
    handleReconcile,
    handleToggleTasks,
    handlePresence,
    handleToggleAllow,
    handleDelete,
  } = useAccountActions({
    selectedUin: activeAccount?.uin ?? selectedUin,
    onRequestConfirm: openConfirm,
    onScheduleSaved: () => schedulerQuery.refetch(),
  });

  const openLogin = useCallback((uin = '') => {
    setLoginInitialUin(uin);
    setLoginOpen(true);
  }, []);

  const guardPetUnsaved = useCallback(
    (proceed: () => void) => {
      if (!petDirty) {
        proceed();
        return;
      }
      openConfirm({
        title: '有未保存的宠物策略',
        description: '当前账号有未保存的宠物托管修改，切换页面将放弃这些改动，确认继续吗？',
        confirmText: '放弃并切换',
        danger: true,
        onConfirm: () => {
          setPetDirty(false);
          proceed();
        },
      });
    },
    [petDirty, openConfirm],
  );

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
        onToggleTheme={toggleTheme}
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
        onAddAccount={() => openLogin('')}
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
          onSaveSchedule={handleSaveSchedule}
          onSelectAccount={(uin) => {
            setSelectedUin(uin);
            setViewMode('account');
          }}
          onRelogin={(uin) => openLogin(uin)}
          onRunAccount={handleRunAccount}
          onAddAccount={() => openLogin('')}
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
          runningKey={runningKey}
          reconciling={reconciling}
          onRunAll={handleRunAll}
          onRunSingle={handleRunSingle}
          onReconcile={handleReconcile}
          onToggleTasks={handleToggleTasks}
          onPresence={handlePresence}
          onToggleAllow={handleToggleAllow}
          onRelogin={(uin) => openLogin(uin)}
          onDelete={handleDelete}
          onPetDirtyChange={setPetDirty}
          onOpenMobileSidebar={() => setMobileSidebarOpen(true)}
        />
      ) : (
        <div className="flex flex-1 flex-col items-center justify-center p-8 text-center">
          <div className="mb-4 flex h-14 w-14 items-center justify-center rounded-2xl border border-[var(--line-subtle)] bg-[var(--bg-surface)]">
            <Smartphone className="h-7 w-7 text-[var(--tint-blue)]" />
          </div>
          <h2 className="text-[18px] font-semibold tracking-tight text-[var(--label-primary)]">
            开始托管你的 QQ 账号
          </h2>
          <p className="mt-1.5 max-w-sm text-[13px] text-[var(--label-secondary)]">
            登录账号后即可自动完成每日任务与 QQ 宠物全天候托管。
          </p>
          <Button
            variant="primary"
            size="md"
            icon={<Plus className="h-4 w-4" />}
            onClick={() => openLogin('')}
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
          queryClient.invalidateQueries({ queryKey: queryKeys.accounts });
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
        onAddAccount={() => openLogin('')}
      />

      <ConfirmDialog
        open={confirmState.open}
        title={confirmState.title}
        description={confirmState.description}
        confirmText={confirmState.confirmText}
        danger={confirmState.danger}
        onConfirm={confirmState.onConfirm}
        onCancel={() => setConfirmState((prev) => ({ ...prev, open: false }))}
      />
    </div>
  );
}
