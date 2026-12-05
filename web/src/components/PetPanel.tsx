import { useEffect, useMemo, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { RefreshCw } from 'lucide-react';
import { api } from '../api';
import { useToast } from '../hooks/useToast';
import { queryKeys } from '../lib/queryKeys';
import {
  checkNotificationPermission,
  hasNativeLocalNotifications,
  requestNotificationPermission,
  sendLocalNotification,
  sendLocalNotificationDetailed,
} from '../lib/nativeBridge';
import { greeting, type AlertActionBtn } from './pet/petUtils';
import { AlertStrip } from './pet/PetPrimitives';
import { PetControlCard } from './pet/PetControlCard';
import { PetPerformanceCard } from './pet/PetPerformanceCard';
import { PetStatusCard } from './pet/PetStatusCard';
import { PetTimelineSection } from './pet/PetTimelineSection';
import { usePetActions } from './pet/usePetActions';
import { PetPanelDrawers, type ActivePetDrawer } from './pet/PetPanelDrawers';
import {
  derivePetAlert,
  derivePetAttr,
  derivePetGoalKey,
  derivePetLook,
  derivePetMode,
} from './pet/petViewModels';
import { SegmentedControl } from './ui/SegmentedControl';

interface PetPanelProps {
  uin: string;
  onDirtyChange?: (dirty: boolean) => void;
}

function readInitialDrawer(): ActivePetDrawer {
  const q = new URLSearchParams(window.location.search);
  if (q.get('petSettings') === '1') return 'settings';
  if (q.get('petSchedule') === '1' || q.get('petScheduleEdit') === '1') return 'schedule';
  if (q.get('petSpark') === '1') return 'spark';
  if (q.get('petPk') === '1') return 'pk';
  if (q.get('petDiag') === '1') return 'diag';
  return null;
}

export function PetPanel({ uin, onDirtyChange }: PetPanelProps) {
  const showToast = useToast();
  const [now, setNow] = useState(Date.now());
  const [drawer, setDrawer] = useState<ActivePetDrawer>(readInitialDrawer);
  const [scheduleEditing, setScheduleEditing] = useState(
    () => new URLSearchParams(window.location.search).get('petScheduleEdit') === '1',
  );
  const [drawerReturnTo, setDrawerReturnTo] = useState<'settings' | null>(null);
  const [friendCacheOpen, setFriendCacheOpen] = useState(false);
  const [notifyGranted, setNotifyGranted] = useState(
    () => typeof Notification !== 'undefined' && Notification.permission === 'granted',
  );

  useEffect(() => {
    let active = true;
    void checkNotificationPermission().then((status) => {
      if (active) setNotifyGranted(status === 'granted');
    });
    return () => {
      active = false;
    };
  }, []);
  const notifiedIdsRef = useRef<Set<string>>(new Set());
  const [alertDismissed, setAlertDismissed] = useState(false);
  const dismissedErrorKey = `pet:dismissedError:${uin}`;
  const [dismissedError, setDismissedError] = useState<string>(() => {
    try {
      return localStorage.getItem(dismissedErrorKey) ?? '';
    } catch {
      return '';
    }
  });
  const [settingsGroup, setSettingsGroup] = useState<string | null>(null);

  useEffect(() => {
    try {
      setDismissedError(localStorage.getItem(dismissedErrorKey) ?? '');
    } catch {
      setDismissedError('');
    }
  }, [dismissedErrorKey]);

  // 1 秒倒计时已隔离至 PetStatusCard 内的 LiveCountdown，主面板仅 15 秒同步一次基准时间
  const drawerOpen = drawer !== null || friendCacheOpen;
  useEffect(() => {
    if (drawerOpen) return;
    setNow(Date.now());
    const t = window.setInterval(() => setNow(Date.now()), 15000);
    return () => window.clearInterval(t);
  }, [drawerOpen]);

  useEffect(() => {
    setAlertDismissed(false);
  }, [uin]);

  useEffect(() => {
    if (!drawerOpen) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        if (friendCacheOpen) setFriendCacheOpen(false);
        else {
          setDrawer(null);
          setDrawerReturnTo(null);
        }
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [drawerOpen, friendCacheOpen]);

  useEffect(() => {
    onDirtyChange?.(false);
  }, [uin, onDirtyChange]);

  const petQuery = useQuery({
    queryKey: queryKeys.pet(uin),
    queryFn: () => api.petOverview(uin),
    enabled: Boolean(uin),
    staleTime: 5000,
    refetchInterval: drawerOpen ? false : 30000,
    refetchIntervalInBackground: false,
    retry: 1,
  });

  const pet = petQuery.data;
  const actions = usePetActions({ uin, pet, onDirtyChange });

  const look = useMemo(() => (pet ? derivePetLook(pet, now) : null), [pet, now]);

  useEffect(() => {
    if (!notifyGranted) return;
    const isNative = hasNativeLocalNotifications();
    for (const a of pet?.alerts ?? []) {
      if (notifiedIdsRef.current.has(a.id)) continue;
      notifiedIdsRef.current.add(a.id);
      if (isNative || document.visibilityState !== 'visible') {
        void sendLocalNotification(
          a.level === 'action' ? '宠物需要你处理' : '宠物提醒',
          a.text,
        );
      }
    }
  }, [pet?.alerts, notifyGranted]);

  if (petQuery.isLoading) {
    return (
      <div className="space-y-4">
        <div className="ui-surface h-44 animate-pulse" />
        <div className="grid gap-4 md:grid-cols-2">
          <div className="ui-surface h-52 animate-pulse" />
          <div className="ui-surface h-52 animate-pulse" />
        </div>
      </div>
    );
  }

  if (petQuery.isError || !pet || !look) {
    return (
      <div className="ui-surface flex flex-col items-center justify-center p-10 text-center">
        <p className="text-[14px] font-medium text-[var(--label-primary)]">
          暂时连不上宠物服务
        </p>
        <p className="mt-1 text-[12px] text-[var(--label-secondary)]">
          {petQuery.error instanceof Error ? petQuery.error.message : '请检查账号登录状态'}
        </p>
        <button
          type="button"
          onClick={() => petQuery.refetch()}
          className="mt-4 inline-flex items-center gap-1.5 rounded-[10px] border border-[var(--line-subtle)] bg-[var(--bg-surface)] px-3.5 py-2 text-[13px] font-medium text-[var(--label-primary)] hover:bg-[var(--bg-hover)]"
        >
          <RefreshCw className="h-3.5 w-3.5" />
          重试
        </button>
      </div>
    );
  }

  const cfg = pet.config;
  const pending = pet.pending;
  const mode = derivePetMode(cfg);
  const goalKey = derivePetGoalKey(cfg);
  const attr = derivePetAttr(cfg);
  const name = pet.petName || pet.nickname || greeting();
  const remainMs = pending ? Math.max(0, pending.expectedEndAtMs - now) : 0;

  const enableNotify = async () => {
    let granted = notifyGranted;
    if (!granted) {
      granted = await requestNotificationPermission();
      setNotifyGranted(granted);
    }
    if (!granted) {
      showToast('未授予通知权限，请在系统设置中允许 AutoSinin 通知', 'error');
      return;
    }
    const res = await sendLocalNotificationDetailed(
      'AutoSinin 本地通知测试',
      '本地系统通知正常，账号异常与宠物提醒将直接弹出',
    );
    showToast(res.reason, res.ok ? 'success' : 'error');
  };

  const sparkUnpoked = (pet.sparkRoster ?? []).filter(
    (s) => !s.pokedToday && !(cfg.sparkBlacklist ?? []).includes(s.uin),
  ).length;
  const alertCount = (pet.alerts ?? []).length;
  const opsCount = sparkUnpoked + alertCount;

  const runAlertAct = (btn: AlertActionBtn, alertId: string) => {
    switch (btn.act) {
      case 'recall':
        actions.recallMutation.mutate();
        void actions.dismissAlert(alertId);
        break;
      case 'settings':
        setSettingsGroup(btn.group ?? null);
        setDrawer('settings');
        break;
      case 'spark':
        setDrawer('spark');
        break;
      case 'diag':
        setDrawer('diag');
        break;
      case 'claim_mail':
        void actions.claimMailFromAlert(alertId);
        break;
      case 'dismiss':
        void actions.dismissAlert(alertId);
        break;
    }
  };

  const alert = derivePetAlert({
    pet,
    now,
    alertDismissed,
    dismissedError,
    onResumePause: () => void actions.pausePet(0),
    onRunAlertAction: runAlertAct,
    onDismissAlert: (alertId) => void actions.dismissAlert(alertId),
    onRecall: () => actions.recallMutation.mutate(),
    onDismissExternalAlert: () => setAlertDismissed(true),
    onDismissLastError: (errText) => {
      setDismissedError(errText);
      try {
        localStorage.setItem(dismissedErrorKey, errText);
      } catch {
        // ignore storage errors
      }
    },
  });

  const isConfigDrawer = drawer === 'settings' || drawer === 'schedule';
  const isOpsDrawer = drawer === 'spark' || drawer === 'pk' || drawer === 'diag';

  const drawerNavNode = isConfigDrawer ? (
    <SegmentedControl
      fullWidth
      value={drawer as 'settings' | 'schedule'}
      onChange={(next) => {
        if (next === 'schedule') setScheduleEditing(false);
        setDrawer(next);
      }}
      options={[
        { value: 'settings', label: '托管设置' },
        { value: 'schedule', label: '排班编排' },
      ]}
    />
  ) : isOpsDrawer ? (
    <SegmentedControl
      fullWidth
      value={drawer as 'spark' | 'pk' | 'diag'}
      onChange={(next) => setDrawer(next)}
      options={[
        {
          value: 'spark',
          label: '火花',
          badge: sparkUnpoked > 0 ? sparkUnpoked : undefined,
        },
        { value: 'pk', label: 'PK' },
        {
          value: 'diag',
          label: '诊断',
          badge: alertCount > 0 ? alertCount : undefined,
        },
      ]}
    />
  ) : undefined;

  return (
    <div className="space-y-5">
      {alert && (
        <AlertStrip
          tint={alert.tint}
          title={alert.title}
          body={alert.body}
          actionLabel={alert.actionLabel}
          onAction={alert.onAction}
          secondaryActionLabel={alert.secondaryActionLabel}
          onSecondaryAction={alert.onSecondaryAction}
          onDismiss={alert.onDismiss}
        />
      )}

      <PetStatusCard
        pet={pet}
        name={name}
        look={look}
        applyPending={actions.applyMutation.isPending}
        runPending={actions.runMutation.isPending}
        recallPending={actions.recallMutation.isPending}
        onToggleEnabled={(enabled) => actions.apply({ enabled })}
        onRun={() => actions.runMutation.mutate()}
        onRecall={() => actions.recallMutation.mutate()}
      />

      <div className="grid gap-5 md:grid-cols-2">
        <PetControlCard
          pet={pet}
          mode={mode}
          goalKey={goalKey}
          attr={attr}
          opsCount={opsCount}
          onApply={actions.apply}
          onOpenScheduleEditor={() => {
            setScheduleEditing(true);
            setDrawer('schedule');
          }}
          onOpenOpsDrawer={() => setDrawer(sparkUnpoked > 0 || alertCount === 0 ? 'spark' : 'diag')}
          onOpenSettingsDrawer={() => setDrawer('settings')}
        />

        <PetPerformanceCard pet={pet} now={now} mode={mode} goalKey={goalKey} attr={attr} />
      </div>

      <PetTimelineSection pet={pet} remainMs={remainMs} />

      <PetPanelDrawers
        pet={pet}
        drawer={drawer}
        setDrawer={setDrawer}
        drawerNavNode={drawerNavNode}
        drawerReturnTo={drawerReturnTo}
        setDrawerReturnTo={setDrawerReturnTo}
        isOpsDrawer={isOpsDrawer}
        scheduleEditing={scheduleEditing}
        settingsGroup={settingsGroup}
        setSettingsGroup={setSettingsGroup}
        friendCacheOpen={friendCacheOpen}
        setFriendCacheOpen={setFriendCacheOpen}
        notifyGranted={notifyGranted}
        onEnableNotify={enableNotify}
        onDirtyChange={onDirtyChange}
        actions={actions}
      />
    </div>
  );
}
