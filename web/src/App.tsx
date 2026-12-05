import { useCallback, useEffect, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Plus, Smartphone } from 'lucide-react';
import { api } from './api';
import { isNativeShell, readApiBaseUrl } from './api/client';
import {
  checkNotificationPermission,
  exitNativeApp,
  listenAppActiveState,
  listenNativeBackButton,
  requestNotificationPermission,
  sendLocalNotification,
} from './lib/nativeBridge';
import { queryKeys } from './lib/queryKeys';
import { useAccountActions, type ConfirmDialogRequest } from './hooks/useAccountActions';
import { useAppNavigation, type AppTabKey } from './hooks/useAppNavigation';
import { useTheme } from './hooks/useTheme';
import { useToast } from './hooks/useToast';
import { AccountDetail } from './components/AccountDetail';
import { DetailSkeleton } from './components/DetailSkeleton';
import { GlobalOverview } from './components/GlobalOverview';
import { LoginSheet } from './components/LoginSheet';
import { ServerConfigDialog } from './components/ServerConfigDialog';
import { AccountSwitcherSheet } from './components/navigation/AccountSwitcherSheet';
import { BottomTabBar } from './components/navigation/BottomTabBar';
import { Button } from './components/ui/Button';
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

export default function App() {
  const queryClient = useQueryClient();
  const showToast = useToast();
  const { theme, toggleTheme } = useTheme();
  const [loginOpen, setLoginOpen] = useState(false);
  const [loginInitialUin, setLoginInitialUin] = useState('');
  const [switcherOpen, setSwitcherOpen] = useState(false);
  const nativeShell = isNativeShell();
  const [hasServerUrl, setHasServerUrl] = useState(() => Boolean(readApiBaseUrl()));
  const needsServerSetup = nativeShell && !hasServerUrl;
  const [serverConfigOpen, setServerConfigOpen] = useState(() => needsServerSetup);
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

  const [appActive, setAppActive] = useState(
    () => typeof document === 'undefined' || document.visibilityState === 'visible',
  );
  const lastBackPressRef = useRef(0);
  const promptedNotifyRef = useRef(false);
  const prevAccountsRef = useRef<
    Map<string, { online: boolean; verifyReason: string; riskRestricted: boolean }>
  >(new Map());
  const accountsHydratedRef = useRef(false);
  const apiEnabled = !needsServerSetup;

  const healthQuery = useQuery({
    queryKey: queryKeys.health,
    queryFn: api.health,
    enabled: apiEnabled,
    refetchInterval: appActive ? 30000 : false,
    refetchIntervalInBackground: false,
  });
  const signHealthQuery = useQuery({
    queryKey: queryKeys.signHealth,
    queryFn: api.signHealth,
    enabled: apiEnabled,
    refetchInterval: appActive ? 30000 : false,
    refetchIntervalInBackground: false,
  });
  const tasksQuery = useQuery({
    queryKey: queryKeys.tasks,
    queryFn: api.tasks,
    enabled: apiEnabled,
    staleTime: Infinity,
  });
  const accountsQuery = useQuery({
    queryKey: queryKeys.accounts,
    queryFn: api.accounts,
    enabled: apiEnabled,
    refetchInterval: appActive ? 10000 : false,
    refetchIntervalInBackground: false,
  });
  const schedulerQuery = useQuery({
    queryKey: queryKeys.scheduler,
    queryFn: api.scheduler,
    enabled: apiEnabled,
    refetchInterval: appActive ? 30000 : false,
    refetchIntervalInBackground: false,
  });

  const accounts = Array.isArray(accountsQuery.data) ? accountsQuery.data : [];
  const accountsLoading = accountsQuery.isPending;

  const {
    activeTab,
    setActiveTab,
    selectedUin,
    setSelectedUin,
    activeAccount,
  } = useAppNavigation(accounts);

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

  // Request native notification permission once after server is configured
  useEffect(() => {
    if (!nativeShell || !apiEnabled || promptedNotifyRef.current) return;
    promptedNotifyRef.current = true;
    void checkNotificationPermission().then(async (status) => {
      if (status === 'prompt') {
        const granted = await requestNotificationPermission();
        if (granted) {
          void sendLocalNotification(
            'AutoSinin 本地通知已开启',
            '后续账号掉线、风控与宠物异常将弹出系统提醒',
          );
        }
      }
    });
  }, [nativeShell, apiEnabled]);

  // Fire local notifications when an account transitions to verify / risk / unexpected offline
  useEffect(() => {
    if (!accountsQuery.data || !Array.isArray(accountsQuery.data)) return;
    const prev = prevAccountsRef.current;
    const next = new Map<string, { online: boolean; verifyReason: string; riskRestricted: boolean }>();
    for (const acc of accountsQuery.data) {
      const curr = {
        online: Boolean(acc.online),
        verifyReason: acc.verifyReason ?? '',
        riskRestricted: Boolean(acc.riskRestricted),
      };
      next.set(acc.uin, curr);
      if (!accountsHydratedRef.current) continue;
      const old = prev.get(acc.uin);
      if (!old) continue;
      const label = acc.nickname ? `${acc.nickname} (${acc.uin})` : acc.uin;
      if (curr.verifyReason && curr.verifyReason !== old.verifyReason) {
        void sendLocalNotification('账号需要重新登录', `${label}：${curr.verifyReason}`);
      } else if (curr.riskRestricted && !old.riskRestricted) {
        void sendLocalNotification('账号触发风控受限', `${label} 已触发风控，请检查任务状态`);
      } else if (old.online && !curr.online && acc.presenceMode !== 'MANUAL_OFFLINE') {
        void sendLocalNotification('账号已离线', `${label} 长连接已断开`);
      }
    }
    prevAccountsRef.current = next;
    accountsHydratedRef.current = true;
  }, [accountsQuery.data]);

  // Pause polling in background & refresh immediately when returning to foreground
  useEffect(() => {
    return listenAppActiveState((active) => {
      setAppActive(active);
      if (active && apiEnabled) {
        void queryClient.invalidateQueries();
      }
    });
  }, [apiEnabled, queryClient]);

  // Android hardware back button: close modal/drawer -> return to overview -> double-tap to exit
  useEffect(() => {
    if (!nativeShell) return;
    return listenNativeBackButton(() => {
      if (confirmState.open) {
        setConfirmState((prev) => ({ ...prev, open: false }));
        return;
      }
      if (serverConfigOpen && !needsServerSetup) {
        setServerConfigOpen(false);
        return;
      }
      if (loginOpen) {
        setLoginOpen(false);
        return;
      }
      if (switcherOpen) {
        setSwitcherOpen(false);
        return;
      }
      if (document.querySelector('[role="dialog"]')) {
        window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
        return;
      }
      if (activeTab !== 'overview') {
        setActiveTab('overview');
        return;
      }
      const now = Date.now();
      if (now - lastBackPressRef.current < 2000) {
        exitNativeApp();
      } else {
        lastBackPressRef.current = now;
        showToast('再按一次退出应用', 'info');
      }
    });
  }, [
    nativeShell,
    confirmState.open,
    serverConfigOpen,
    needsServerSetup,
    loginOpen,
    switcherOpen,
    activeTab,
    setActiveTab,
    showToast,
  ]);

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

  const handleTabChange = useCallback(
    (nextTab: AppTabKey) => {
      if (nextTab === activeTab) return;
      guardPetUnsaved(() => setActiveTab(nextTab));
    },
    [activeTab, guardPetUnsaved, setActiveTab],
  );

  const handleSelectAccount = useCallback(
    (uin: string, targetTab?: 'tasks' | 'pet' | 'activity') => {
      const nextTab = targetTab ?? (activeTab === 'overview' ? 'tasks' : activeTab);
      if (uin === activeAccount?.uin && nextTab === activeTab) return;
      guardPetUnsaved(() => {
        setSelectedUin(uin);
        setActiveTab(nextTab);
      });
    },
    [activeAccount?.uin, activeTab, guardPetUnsaved, setActiveTab, setSelectedUin],
  );

  const issueCount = accounts.filter((a) => a.verifyReason || a.riskRestricted).length;
  const todoCount =
    activeAccount && activeAccount.totalCount > activeAccount.doneCount
      ? activeAccount.totalCount - activeAccount.doneCount
      : 0;

  return (
    <div className="ui-shell">
      {activeTab === 'overview' ? (
        <GlobalOverview
          accounts={accounts}
          health={healthQuery.data}
          signHealth={signHealthQuery.data}
          scheduler={schedulerQuery.data}
          theme={theme}
          onToggleTheme={toggleTheme}
          onOpenServerConfig={nativeShell ? () => setServerConfigOpen(true) : undefined}
          onSaveSchedule={handleSaveSchedule}
          onSelectAccount={(uin, nextTab) => handleSelectAccount(uin, nextTab)}
          onRelogin={(uin) => openLogin(uin)}
          onRunAccount={handleRunAccount}
          onAddAccount={() => openLogin('')}
        />
      ) : accountsLoading ? (
        <DetailSkeleton />
      ) : activeAccount ? (
        <AccountDetail
          account={activeAccount}
          accountCount={accounts.length}
          tab={activeTab}
          theme={theme}
          onToggleTheme={toggleTheme}
          tasks={Array.isArray(tasksQuery.data) ? tasksQuery.data : []}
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
          onOpenAccountSwitcher={() => setSwitcherOpen(true)}
        />
      ) : (
        <div className="flex flex-1 flex-col items-center justify-center p-8 pb-28 text-center">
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

      <BottomTabBar
        activeTab={activeTab}
        onChange={handleTabChange}
        issueCount={issueCount}
        todoCount={todoCount}
      />

      <AccountSwitcherSheet
        open={switcherOpen}
        accounts={accounts}
        selectedUin={activeAccount?.uin ?? null}
        onClose={() => setSwitcherOpen(false)}
        onSelect={(uin) => handleSelectAccount(uin)}
        onAddAccount={() => openLogin('')}
      />

      <LoginSheet
        open={loginOpen}
        initialUin={loginInitialUin}
        onClose={() => setLoginOpen(false)}
        onSuccess={(uin) => {
          setSelectedUin(uin);
          setActiveTab('tasks');
          queryClient.invalidateQueries({ queryKey: queryKeys.accounts });
          showToast(`账号 ${uin} 已上线`, 'success');
        }}
      />

      <ServerConfigDialog
        open={serverConfigOpen}
        required={needsServerSetup}
        onClose={() => setServerConfigOpen(false)}
        onSaved={() => {
          setHasServerUrl(Boolean(readApiBaseUrl()));
          setServerConfigOpen(false);
          queryClient.invalidateQueries();
          showToast('服务器连接已更新', 'success');
        }}
      />

      <ConfirmDialog
        open={confirmState.open}
        title={confirmState.title}
        description={confirmState.description}
        confirmText={confirmState.confirmText}
        danger={confirmState.danger}
        onCancel={() => setConfirmState((prev) => ({ ...prev, open: false }))}
        onConfirm={confirmState.onConfirm}
      />
    </div>
  );
}
