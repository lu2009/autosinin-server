import { lazy, Suspense, useEffect, useMemo, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  BookOpen,
  Briefcase,
  ChevronRight,
  Coins,
  Compass,
  Droplets,
  Flame,
  RefreshCw,
  SlidersHorizontal,
  Smile,
  Sparkles,
  Zap,
} from 'lucide-react';
import { api, PetConfigDto, PetOverviewDto, PetScheduleDto } from '../api';
import {
  C,
  Mood,
  STATUS_REWARD_NAMES,
  attrTotal,
  buildCareerOptions,
  clock,
  countdown,
  durationMinutes,
  employedSubtitle,
  friendlyError,
  greeting,
  groupTimeline,
  isNarrative,
  kindDoing,
  kindLabel,
  metric,
  normalizeRewards,
  resolveAlertActions,
  rewardTotal,
  type AlertActionBtn,
} from './pet/petUtils';
import {
  AlertStrip,
  PetDrawerNavContext,
  PetGlyph,
  Ring,
  TimelineRow,
} from './pet/PetPrimitives';
const SettingsSheet = lazy(() => import('./pet/SettingsSheet').then((m) => ({ default: m.SettingsSheet })));
const DiagnosticsSheet = lazy(() => import('./pet/DiagnosticsSheet').then((m) => ({ default: m.DiagnosticsSheet })));
const ScheduleSheet = lazy(() => import('./pet/ScheduleSheet').then((m) => ({ default: m.ScheduleSheet })));
const SparkSheet = lazy(() => import('./pet/SparkSheet').then((m) => ({ default: m.SparkSheet })));
const FriendCacheSheet = lazy(() => import('./pet/ExtraSheets').then((m) => ({ default: m.FriendCacheSheet })));

function LiveCountdown({ targetMs, tint }: { targetMs: number; tint: string }) {
  const [tick, setTick] = useState(() => Date.now());
  useEffect(() => {
    const t = window.setInterval(() => setTick(Date.now()), 1000);
    return () => window.clearInterval(t);
  }, []);
  const remain = Math.max(0, targetMs - tick);
  if (remain <= 0) return null;
  return (
    <div
      className="tabular-nums mt-2 text-[26px] font-semibold leading-none tracking-tight"
      style={{ color: tint }}
    >
      {countdown(remain)}
    </div>
  );
}
import { Badge } from './ui/Badge';
import { Button } from './ui/Button';
import { GroupedList } from './ui/GroupedList';
import { SegmentedControl } from './ui/SegmentedControl';
import { Switch } from './ui/Switch';

interface PetPanelProps {
  uin: string;
  onDirtyChange?: (dirty: boolean) => void;
}

type ActiveDrawer = null | 'settings' | 'schedule' | 'spark' | 'diag';

export function PetPanel({ uin, onDirtyChange }: PetPanelProps) {
  const queryClient = useQueryClient();
  const [now, setNow] = useState(Date.now());
  const [drawer, setDrawer] = useState<ActiveDrawer>(() => {
    const q = new URLSearchParams(window.location.search);
    if (q.get('petSettings') === '1') return 'settings';
    if (q.get('petSchedule') === '1' || q.get('petScheduleEdit') === '1') return 'schedule';
    if (q.get('petSpark') === '1') return 'spark';
    if (q.get('petDiag') === '1') return 'diag';
    return null;
  });
  const [scheduleEditing, setScheduleEditing] = useState(
    () => new URLSearchParams(window.location.search).get('petScheduleEdit') === '1',
  );
  const [friendCacheOpen, setFriendCacheOpen] = useState(false);
  const [timelineExpanded, setTimelineExpanded] = useState(false);
  const [notifyGranted, setNotifyGranted] = useState(
    () => typeof Notification !== 'undefined' && Notification.permission === 'granted',
  );
  const notifiedRef = useRef<Set<string>>(
    new Set<string>(JSON.parse(localStorage.getItem('petNotified') ?? '[]')),
  );
  const [alertDismissed, setAlertDismissed] = useState(false);
  const [settingsGroup, setSettingsGroup] = useState<string | null>(null);
  const [toast, setToast] = useState<{ id: number; text: string; tone: 'info' | 'success' | 'danger' } | null>(null);
  const toastTimerRef = useRef<number | null>(null);

  const showToast = (text: string, tone: 'info' | 'success' | 'danger' = 'info') => {
    if (toastTimerRef.current) window.clearTimeout(toastTimerRef.current);
    const id = Date.now();
    setToast({ id, text, tone });
    toastTimerRef.current = window.setTimeout(() => {
      setToast((cur) => (cur?.id === id ? null : cur));
    }, 3000);
  };

  useEffect(() => {
    return () => {
      if (toastTimerRef.current) window.clearTimeout(toastTimerRef.current);
    };
  }, []);

  // 1 秒倒计时已隔离至 LiveCountdown 叶子组件，主面板仅 15 秒同步一次状态基准时间
  const drawerOpen = drawer !== null || friendCacheOpen;
  useEffect(() => {
    if (drawerOpen) return;
    setNow(Date.now());
    const t = window.setInterval(() => setNow(Date.now()), 15000);
    return () => window.clearInterval(t);
  }, [drawerOpen]);

  const prevUin = useRef(uin);
  useEffect(() => {
    if (prevUin.current === uin) return;
    prevUin.current = uin;
    setDrawer(null);
    setScheduleEditing(false);
    setFriendCacheOpen(false);
    setTimelineExpanded(false);
    setAlertDismissed(false);
    setSettingsGroup(null);
    onDirtyChange?.(false);
  }, [uin, onDirtyChange]);

  const petQuery = useQuery({
    queryKey: ['pet', uin],
    queryFn: () => api.petOverview(uin),
    enabled: Boolean(uin),
    staleTime: 5000,
    refetchInterval: drawerOpen ? 30000 : 15000,
    refetchIntervalInBackground: false,
    retry: false,
  });

  const applyMutation = useMutation({
    mutationFn: (config: PetConfigDto) => api.setPetConfig(uin, config),
    onMutate: async (config) => {
      await queryClient.cancelQueries({ queryKey: ['pet', uin] });
      const prev = queryClient.getQueryData<PetOverviewDto>(['pet', uin]);
      if (prev) queryClient.setQueryData(['pet', uin], { ...prev, config });
      return { prev };
    },
    onSuccess: (saved) => {
      queryClient.setQueryData<PetOverviewDto>(['pet', uin], (prev) =>
        prev ? { ...prev, config: saved } : prev,
      );
      onDirtyChange?.(false);
    },
    onError: (_err, _config, ctx) => {
      if (ctx?.prev) queryClient.setQueryData(['pet', uin], ctx.prev);
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: ['pet', uin] }),
  });

  const runMutation = useMutation({
    mutationFn: () => api.petRun(uin),
    onSuccess: (res) => {
      showToast(res.message || '已触发巡检', 'success');
      const key = ['pet', uin];
      const before = queryClient.getQueryData<PetOverviewDto>(key)?.lastCycleAtMs ?? 0;
      void queryClient.invalidateQueries({ queryKey: key });
      const retry = (delay: number) => {
        window.setTimeout(async () => {
          const current = queryClient.getQueryData<PetOverviewDto>(key)?.lastCycleAtMs ?? 0;
          if (current === before) {
            await queryClient.invalidateQueries({ queryKey: key });
          }
        }, delay);
      };
      retry(1500);
      retry(4000);
    },
    onError: (err) => {
      showToast(`巡检失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    },
  });

  const recallMutation = useMutation({
    mutationFn: () => api.petRecall(uin),
    onSuccess: (updated) => {
      queryClient.setQueryData(['pet', uin], updated);
      void queryClient.invalidateQueries({ queryKey: ['pet', uin] });
      showToast('已发送召回指令', 'success');
    },
    onError: (err) => {
      showToast(`召回失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    },
  });

  const pkMutation = useMutation({
    mutationFn: () => api.petPk(uin),
    onSuccess: (updated) => {
      queryClient.setQueryData(['pet', uin], updated);
      void queryClient.invalidateQueries({ queryKey: ['pet', uin] });
      showToast('已触发 PK', 'success');
    },
    onError: (err) => {
      showToast(`PK 失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    },
  });

  const pet = petQuery.data;

  const look = useMemo(() => {
    if (!pet) return null;
    const cfg = pet.config;
    const pending = pet.pending;
    const remainMs = pending ? Math.max(0, pending.expectedEndAtMs - now) : 0;
    const progress =
      pending && pending.durationSec > 0
        ? Math.min(1, Math.max(0, 1 - remainMs / (pending.durationSec * 1000)))
        : null;

    if (!cfg.enabled) {
      return {
        tint: C.rest,
        mood: 'SLEEP' as Mood,
        title: '托管已暂停',
        subtitle: '已暂停，不会安排任务',
        progress: null,
        showRing: false,
        countdownTargetMs: null,
        narrative: null,
        narrativePlaceholder: null,
      };
    }
    if (pet.pausedUntilMs > now) {
      return {
        tint: C.warning,
        mood: 'SLEEP' as Mood,
        title: '已手动暂停',
        subtitle: `暂停至 ${clock(pet.pausedUntilMs)}${pet.pauseReason ? ` · ${pet.pauseReason}` : ''}`,
        progress: null,
        showRing: false,
        countdownTargetMs: pet.pausedUntilMs,
        narrative: null,
        narrativePlaceholder: null,
      };
    }
    if (!pet.petId) {
      return {
        tint: C.warning,
        mood: 'WORRIED' as Mood,
        title: '未读取到宠物',
        subtitle: friendlyError(pet.lastError) || '账号可能尚未开通 QQ 宠物',
        progress: null,
        showRing: false,
        countdownTargetMs: null,
        narrative: null,
        narrativePlaceholder: null,
      };
    }
    if (pending) {
      const external = pending.external;
      const taskTint =
        pending.kind === 'care' ? C.care : pending.kind === 'rest' ? C.rest : C.accent;
      if (pending.external && pending.hired) {
        return {
          tint: C.accent,
          mood: 'BUSY' as Mood,
          title: '被好友雇去打工了',
          subtitle: employedSubtitle(cfg),
          progress,
          showRing: true,
          countdownTargetMs: remainMs > 0 ? pending.expectedEndAtMs : null,
          narrative: null,
          narrativePlaceholder: null,
        };
      }
      const validNarrative = isNarrative(pending.narrative) ? pending.narrative : null;
      return {
        tint: taskTint,
        mood: 'BUSY' as Mood,
        title: external ? '宠物外出中' : kindDoing(pending.kind),
        subtitle: external
          ? `${kindLabel(pending.kind)}${pending.name ? `「${pending.name}」` : ''} · 不是系统开的，结束后接手`
          : pending.name || kindLabel(pending.kind),
        progress,
        showRing: true,
        countdownTargetMs: remainMs > 0 ? pending.expectedEndAtMs : null,
        narrative: external ? null : validNarrative,
        narrativePlaceholder: !external && !validNarrative ? '叙事稍后更新…' : null,
      };
    }
    if (!pet.online) {
      return {
        tint: C.warning,
        mood: 'WORRIED' as Mood,
        title: '等待账号上线',
        subtitle: '长连接恢复后自动继续托管',
        progress: null,
        showRing: true,
        countdownTargetMs: null,
        narrative: null,
        narrativePlaceholder: null,
      };
    }
    const wake = pet.nextWakeAtMs;
    return {
      tint: C.accent,
      mood: 'AWAKE' as Mood,
      title: '稍作休息',
      subtitle: wake > now ? `下一次 ${clock(wake)} 醒来` : '正在安排下一件事',
      progress: null,
      showRing: wake <= now,
      countdownTargetMs: wake > now ? wake : null,
      narrative: null,
      narrativePlaceholder: null,
    };
  }, [pet, now]);

  useEffect(() => {
    if (!notifyGranted || typeof Notification === 'undefined') return;
    for (const a of pet?.alerts ?? []) {
      const key = `${a.id}|${a.incident}`;
      if (notifiedRef.current.has(key)) continue;
      notifiedRef.current.add(key);
      void (async () => {
        try {
          const reg =
            'serviceWorker' in navigator ? await navigator.serviceWorker.getRegistration() : null;
          if (reg) {
            await reg.showNotification('QQ 宠物 · 提醒', {
              body: a.text,
              tag: a.id,
              icon: '/icon.svg',
            });
          } else {
            new Notification('QQ 宠物 · 提醒', { body: a.text, tag: a.id });
          }
        } catch {
          // ignore
        }
      })();
    }
    localStorage.setItem('petNotified', JSON.stringify([...notifiedRef.current].slice(-200)));
  }, [pet?.alerts, notifyGranted]);

  if (petQuery.isLoading) {
    return (
      <div className="ui-surface flex min-h-[240px] items-center justify-center gap-2 text-[13px] text-[var(--label-secondary)]">
        <RefreshCw className="h-4 w-4 animate-spin" />
        正在读取宠物状态…
      </div>
    );
  }

  if (petQuery.error || !pet || !look) {
    return (
      <div className="ui-surface p-6 text-[13px] text-[var(--label-secondary)]">
        宠物模块不可用：
        {petQuery.error instanceof Error ? petQuery.error.message : '未知错误'}
      </div>
    );
  }

  const cfg = pet.config;
  const scheduleCfg = cfg.schedule ?? { enabled: false, wrap: 'loop', steps: [], rules: [] };
  const pending = pet.pending;
  const customSchedule = scheduleCfg.enabled && scheduleCfg.steps.some((s) => s.enabled);
  const onlyAdventure =
    !customSchedule &&
    (cfg.advMode === 'only' || (!cfg.workEnabled && !cfg.studyEnabled && cfg.adventureEnabled));
  const mode: 'auto' | 'only' | 'custom' = customSchedule
    ? 'custom'
    : onlyAdventure
      ? 'only'
      : 'auto';
  const goalKey: 'gold' | 'points' | 'attr' =
    cfg.goal === 'POINTS' ? 'points' : cfg.goal === 'ATTR' ? 'attr' : 'gold';
  const attr = cfg.balancedStudy ? '均衡' : cfg.studyAttr || '任意';
  const name = pet.petName || pet.nickname || greeting();
  const remainMs = pending ? Math.max(0, pending.expectedEndAtMs - now) : 0;
  const hasSnapshot = pet.petId !== '';

  const apply = (patch: Partial<PetConfigDto>) => {
    applyMutation.mutate({ ...cfg, ...patch });
  };
  const saveSchedule = async (next: PetScheduleDto) => {
    await applyMutation.mutateAsync({ ...pet.config, schedule: next });
  };
  const refreshCatalog = async () => {
    await api.petRefreshCatalog(pet.uin);
    await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
  };
  const enableNotify = async () => {
    if (typeof Notification === 'undefined') return;
    const p = await Notification.requestPermission();
    setNotifyGranted(p === 'granted');
  };
  const unblockPk = async (target?: string) => {
    await api.petUnblockPk(pet.uin, target);
    await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
  };
  const dismissAlert = async (id: string) => {
    try {
      const updated = await api.petDismissAlert(pet.uin, id);
      queryClient.setQueryData(['pet', pet.uin], updated);
      await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
    } catch (err) {
      showToast(`关闭提醒失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    }
  };
  const claimMailFromAlert = async (alertId: string) => {
    try {
      const res = await api.petClaimMail(pet.uin);
      showToast(res.message || '已触发领邮件', res.ok ? 'success' : 'info');
      await dismissAlert(alertId);
    } catch (err) {
      showToast(`领邮件失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    }
  };
  const resetSchedule = async () => {
    const updated = await api.petResetSchedule(pet.uin);
    queryClient.setQueryData(['pet', pet.uin], updated);
    await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
    showToast('已重置排班游标', 'success');
  };
  const refreshSparks = async () => {
    try {
      const list = await api.petRefreshSparks(pet.uin);
      await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
      showToast(`已刷新火花名单（${list.length} 人）`, 'success');
    } catch (err) {
      showToast(`刷新火花失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    }
  };
  const pokeSpark = async (target: string) => {
    try {
      await api.petPokeSpark(pet.uin, target);
      await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
      showToast('已补踩火花', 'success');
    } catch (err) {
      showToast(`补踩失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    }
  };
  const pausePet = async (minutes: number) => {
    try {
      await api.petPause(pet.uin, minutes, minutes === 0 ? '' : '手动暂停');
      await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
      showToast(minutes === 0 ? '已恢复托管' : `已暂停 ${minutes} 分钟`, 'success');
    } catch (err) {
      showToast(`操作失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    }
  };
  const pokeSparkMany = async (uins: string[]) => {
    if (uins.length === 0) return;
    try {
      const res = await api.petPokeSparkBatch(pet.uin, uins);
      await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
      showToast(`已批量补踩 ${res.count} 位好友`, 'success');
    } catch (err) {
      showToast(`批量补踩失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    }
  };
  const toggleSparkBlacklist = (targetUin: string, blocked: boolean) => {
    const list = pet.config.sparkBlacklist ?? [];
    apply({
      sparkBlacklist: blocked
        ? [...new Set([...list, targetUin])]
        : list.filter((u) => u !== targetUin),
    });
  };
  const setSparkBlacklist = (list: string[]) => {
    apply({
      sparkBlacklist: [...new Set(list.map((x) => x.trim()).filter(Boolean))].slice(0, 500),
    });
  };

  const sparkUnpoked = (pet.sparkRoster ?? []).filter(
    (s) => !s.pokedToday && !(pet.config.sparkBlacklist ?? []).includes(s.uin),
  ).length;
  const alertCount = (pet.alerts ?? []).length;
  const opsCount = sparkUnpoked + alertCount;

  const runAlertAct = (btn: AlertActionBtn, alertId: string) => {
    switch (btn.act) {
      case 'recall':
        recallMutation.mutate();
        void dismissAlert(alertId);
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
        void claimMailFromAlert(alertId);
        break;
      case 'dismiss':
        void dismissAlert(alertId);
        break;
    }
  };

  let alert: {
    tint: string;
    title: string;
    body: string;
    actionLabel?: string;
    onAction?: () => void;
    secondaryActionLabel?: string;
    onSecondaryAction?: () => void;
    onDismiss?: () => void;
  } | null = null;

  if (pet.pausedUntilMs > now) {
    alert = {
      tint: C.warning,
      title: `已手动暂停至 ${clock(pet.pausedUntilMs)}`,
      body: pet.pauseReason ? `原因：${pet.pauseReason}。到期后自动恢复，也可随时提前恢复。` : '到期后自动恢复，也可随时提前恢复。',
      actionLabel: '立即恢复',
      onAction: () => void pausePet(0),
    };
  } else if (alertCount > 0) {
    const first = pet.alerts[0];
    const ui = resolveAlertActions(first);
    alert = {
      tint: first.level === 'action' ? C.warning : C.accent,
      title: ui.title,
      body: first.text,
      actionLabel: ui.primary.label,
      onAction: () => runAlertAct(ui.primary, first.id),
      secondaryActionLabel: ui.secondary?.label,
      onSecondaryAction: ui.secondary ? () => runAlertAct(ui.secondary!, first.id) : undefined,
      onDismiss: ui.showDismissX ? () => void dismissAlert(first.id) : undefined,
    };
  } else if (pending?.external === true && !alertDismissed) {
    alert = {
      tint: C.care,
      title: pending.hired ? '被好友雇去打工了' : '宠物外出中',
      body: `${pending.kindCn}「${pending.name || pending.storyId.slice(0, 12)}」进行中，结束后自动接手。`,
      actionLabel: pending.hired && pet.online ? '立即召回' : '知道了',
      onAction: pending.hired && pet.online ? () => recallMutation.mutate() : () => setAlertDismissed(true),
      onDismiss: pending.hired && pet.online ? () => setAlertDismissed(true) : undefined,
    };
  } else if (pet.lastError && !alertDismissed) {
    alert = {
      tint: C.danger,
      title: '运行提示',
      body: friendlyError(pet.lastError),
      actionLabel: '关闭',
      onAction: () => setAlertDismissed(true),
    };
  }

  const vitals = [
    { key: 'hunger', label: '体力', value: pet.hunger, tint: C.work, Icon: Zap },
    { key: 'clean', label: '清洁', value: pet.clean, tint: C.adventure, Icon: Droplets },
    { key: 'feel', label: '心情', value: pet.feel, tint: C.care, Icon: Smile },
  ] as const;

  const studyWorkMin = (pet.minutes.study ?? 0) + (pet.minutes.work ?? 0);
  const adventureMin = pet.minutes.adventure ?? 0;
  const busyTotal = Math.max(1, studyWorkMin + adventureMin);
  const rewards = normalizeRewards(pet.rewards);
  const goldDelta =
    pet.goldDelta !== undefined
      ? pet.goldDelta
      : pet.goldStart >= 0
        ? Math.round(pet.gold - pet.goldStart)
        : 0;
  const earningsMode: 'gold' | 'points' | 'attr' = mode === 'auto' ? goalKey : 'gold';
  const earningsHero =
    earningsMode === 'gold'
      ? goldDelta
      : earningsMode === 'points'
        ? rewardTotal(rewards, '工分')
        : attrTotal(rewards, attr);
  const heroLabel =
    earningsMode === 'gold'
      ? '金币'
      : earningsMode === 'points'
        ? '工分'
        : attr === '均衡' || attr === '任意' || !attr
          ? '属性'
          : attr;
  const heroTint =
    earningsMode === 'gold'
      ? goldDelta >= 0
        ? 'var(--tint-green-text)'
        : 'var(--tint-red-text)'
      : 'var(--tint-green-text)';
  const rewardChips = rewards.filter(([k, v]) => v !== 0 && !STATUS_REWARD_NAMES.has(k));
  const goldCurve = pet.goldCurve ?? [];
  const adventureCatalog = pet.catalog?.adventures ?? [];
  const careerOptions = buildCareerOptions(pet.catalog);
  const modeDetail =
    mode === 'auto'
      ? '按下面选的目标算出今天的最优安排，每做完一趟重新算。'
      : mode === 'only'
        ? '不学习、不打工，只刷冒险；刷哪个在下面选。'
        : '按你排好的顺序做，做完一步进下一步。';
  const goalDetail =
    goalKey === 'gold'
      ? '今天以攒金币为主，冒险金币也算在内。'
      : goalKey === 'points'
        ? '今天以攒工分为主，但最终金币不能比早上少；按当时折扣算净亏钱的工不排。'
        : '今天以练属性为主，但最终金币不能比早上少。';

  const groupedTimeline = groupTimeline([...pet.timeline].reverse()).slice(0, 30);
  const visibleTimeline = timelineExpanded ? groupedTimeline : groupedTimeline.slice(0, 8);

  // Unified multi-tab navigation bars injected into the 2 consolidated Inspector drawers
  const isConfigDrawer = drawer === 'settings' || drawer === 'schedule';
  const isOpsDrawer = drawer === 'spark' || drawer === 'diag';

  const drawerNavNode = isConfigDrawer ? (
    <SegmentedControl
      fullWidth
      value={drawer}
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
      value={drawer}
      onChange={(next) => setDrawer(next)}
      options={[
        {
          value: 'spark',
          label: '火花补踩',
          badge: sparkUnpoked > 0 ? sparkUnpoked : undefined,
        },
        {
          value: 'diag',
          label: '诊断与 PK',
          badge: alertCount > 0 ? alertCount : undefined,
        },
      ]}
    />
  ) : null;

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

      {/* Tier 1: Unified Status & Vitals Hero Card (No redundant top toolbar) */}
      <section className="ui-surface p-5 sm:p-6">
        <div className="grid items-center gap-6 md:grid-cols-12">
          {/* Left 7 cols: Ring + Pet + Live Status */}
          <div className="flex flex-col items-center gap-5 sm:flex-row sm:items-center md:col-span-7">
            <div className="relative flex h-[136px] w-[136px] shrink-0 items-center justify-center">
              <div
                className="aev-glow absolute h-[144px] w-[144px] rounded-full"
                style={{
                  background: `radial-gradient(circle, color-mix(in srgb, ${look.tint} 16%, transparent) 0%, transparent 70%)`,
                }}
              />
              {(look.showRing || look.progress !== null) && (
                <Ring progress={look.progress} tint={look.tint} size={136} />
              )}
              <PetGlyph mood={look.mood} tint={look.tint} size={86} />
            </div>

            <div className="min-w-0 flex-1 text-center sm:text-left">
              <div className="flex flex-wrap items-center justify-center gap-2 sm:justify-start">
                <span className="text-[13px] font-medium text-[var(--label-secondary)]">
                  {name}
                </span>
                <Badge tone={cfg.enabled && pet.online ? 'success' : 'neutral'} dot>
                  {!cfg.enabled ? '已暂停' : pet.online ? '托管中' : '等待上线'}
                </Badge>
              </div>
              <h2 className="mt-1 text-[22px] font-semibold tracking-tight text-[var(--label-primary)]">
                {look.title}
              </h2>
              <p className="mt-0.5 text-[13px] text-[var(--label-secondary)]">{look.subtitle}</p>
              {look.narrative ? (
                <p className="mt-1 truncate text-[12px] italic" style={{ color: look.tint }}>
                  “{look.narrative}”
                </p>
              ) : look.narrativePlaceholder ? (
                <p className="mt-1 text-[12px] text-[var(--label-tertiary)]">
                  {look.narrativePlaceholder}
                </p>
              ) : null}
              {look.countdownTargetMs && (
                <LiveCountdown targetMs={look.countdownTargetMs} tint={look.tint} />
              )}
              {pending && pending.kind !== 'pk' && pet.online && (
                <div className="mt-2.5 flex justify-center sm:justify-start">
                  <Button
                    variant="secondary"
                    size="sm"
                    loading={recallMutation.isPending}
                    onClick={() => recallMutation.mutate()}
                  >
                    立即召回
                  </Button>
                </div>
              )}
            </div>
          </div>

          {/* Right 5 cols: Master Switch + Patrol + 3 Vitals + Gold/Total */}
          <div className="space-y-3.5 border-t border-[var(--line-subtle)] pt-5 md:col-span-5 md:border-t-0 md:border-l md:pt-0 md:pl-6">
            <div className="flex items-center justify-between gap-2">
              <Switch
                checked={cfg.enabled}
                disabled={applyMutation.isPending}
                onChange={(enabled) => apply({ enabled })}
                label={cfg.enabled ? '托管中' : '开启托管'}
              />
              <Button
                variant="secondary"
                size="sm"
                loading={runMutation.isPending}
                icon={<RefreshCw className="h-3.5 w-3.5" />}
                onClick={() => runMutation.mutate()}
              >
                巡检
              </Button>
            </div>

            <div className="space-y-2.5">
              {vitals.map(({ key, label, value, tint, Icon }) => (
                <div key={key} className="flex items-center gap-2.5">
                  <Icon className="h-3.5 w-3.5 shrink-0" style={{ color: tint }} />
                  <span className="w-8 shrink-0 text-[12px] text-[var(--label-secondary)]">
                    {label}
                  </span>
                  <div className="h-1.5 flex-1 overflow-hidden rounded-full bg-[var(--bg-sunken)]">
                    <div
                      className="h-full rounded-full transition-all duration-300"
                      style={{
                        width: `${hasSnapshot ? Math.max(0, Math.min(100, value)) : 0}%`,
                        backgroundColor: tint,
                      }}
                    />
                  </div>
                  <span className="tabular-nums w-8 text-right text-[12px] font-medium text-[var(--label-primary)]">
                    {hasSnapshot ? metric(value) : '—'}
                  </span>
                </div>
              ))}
            </div>

            <div className="flex items-center justify-between border-t border-[var(--line-subtle)] pt-2.5 text-[12px] text-[var(--label-secondary)]">
              <span className="tabular-nums inline-flex items-center gap-1.5 font-medium text-[var(--label-primary)]">
                <Coins className="h-3.5 w-3.5 text-[var(--tint-orange)]" />
                金币 {hasSnapshot ? metric(pet.gold) : '—'}
              </span>
              <span className="tabular-nums inline-flex items-center gap-1.5 font-medium text-[var(--label-primary)]">
                <Sparkles className="h-3.5 w-3.5 text-[var(--tint-blue)]" />
                综合 {hasSnapshot ? metric(pet.total) : '—'}
              </span>
            </div>
          </div>
        </div>
      </section>

      {/* Tier 2: Strictly Symmetric Equal-Height Two-Column Row */}
      <div className="grid gap-5 md:grid-cols-2">
        {/* Left Card: Strategy & Consolidated Inspector Entries */}
        <section className="ui-surface flex flex-col justify-between p-5">
          <div className="space-y-4">
            <div className="flex items-center justify-between">
              <h3 className="text-[14px] font-semibold text-[var(--label-primary)]">托管方式</h3>
              <span className="text-[12px] text-[var(--label-tertiary)]">
                {mode === 'auto' ? '实时最优' : mode === 'only' ? '纯冒险' : '按排班执行'}
              </span>
            </div>

            <SegmentedControl
              fullWidth
              value={mode}
              onChange={(v) => {
                if (v === 'custom') {
                  if (scheduleCfg.steps.length === 0) return;
                  apply({ schedule: { ...scheduleCfg, enabled: true } });
                  return;
                }
                apply(
                  v === 'only'
                    ? {
                        schedule: { ...scheduleCfg, enabled: false },
                        advMode: 'only',
                        workEnabled: true,
                        studyEnabled: true,
                        adventureEnabled: true,
                      }
                    : {
                        schedule: { ...scheduleCfg, enabled: false },
                        advMode: 'auto',
                        workEnabled: true,
                        studyEnabled: true,
                        adventureEnabled: true,
                      },
                );
              }}
              options={[
                { value: 'auto', label: '最优调度' },
                { value: 'only', label: '只冒险' },
                { value: 'custom', label: '排班', disabled: scheduleCfg.steps.length === 0 },
              ]}
            />
            <div className="flex items-center justify-between gap-2 px-0.5 text-[12px] text-[var(--label-secondary)]">
              <span>{modeDetail}</span>
              {scheduleCfg.steps.length === 0 && mode !== 'custom' && (
                <button
                  type="button"
                  onClick={() => {
                    setScheduleEditing(true);
                    setDrawer('schedule');
                  }}
                  className="shrink-0 font-medium text-[var(--tint-blue)] hover:underline"
                >
                  去排班
                </button>
              )}
            </div>

            {mode === 'auto' && (
              <div className="space-y-2.5">
                <SegmentedControl
                  fullWidth
                  value={goalKey}
                  onChange={(k) =>
                    apply({
                      goal: k === 'points' ? 'POINTS' : k === 'attr' ? 'ATTR' : 'GOLD',
                    })
                  }
                  options={[
                    { value: 'gold', label: '金币优先' },
                    { value: 'points', label: '工分优先' },
                    { value: 'attr', label: '属性优先' },
                  ]}
                />
                <p className="px-0.5 text-[12px] text-[var(--label-tertiary)]">{goalDetail}</p>

                {goalKey === 'attr' && (
                  <div className="flex flex-wrap items-center justify-between gap-2 rounded-[11px] bg-[var(--bg-sunken)] px-3 py-2.5">
                    <span className="text-[12px] font-medium text-[var(--label-secondary)]">
                      练什么
                    </span>
                    <div className="flex flex-wrap items-center gap-1.5">
                      {(['力量', '智力', '魅力', '均衡'] as const).map((a) => {
                        const selected = a === '均衡' ? attr === '均衡' || attr === '任意' : attr === a;
                        return (
                          <button
                            key={a}
                            type="button"
                            onClick={() =>
                              apply({
                                balancedStudy: a === '均衡',
                                studyAttr: a === '均衡' ? '' : a,
                              })
                            }
                            className={`rounded-full px-3 py-1 text-[12px] font-medium transition-colors ${
                              selected
                                ? 'bg-[var(--tint-blue)] text-white'
                                : 'bg-[var(--bg-surface)] text-[var(--label-secondary)] hover:text-[var(--label-primary)]'
                            }`}
                          >
                            {a}
                          </button>
                        );
                      })}
                    </div>
                  </div>
                )}

                {goalKey === 'points' && (
                  <div className="flex flex-wrap items-center justify-between gap-2 rounded-[11px] bg-[var(--bg-sunken)] px-3 py-2.5">
                    <span className="text-[12px] font-medium text-[var(--label-secondary)]">
                      去哪打工
                    </span>
                    <select
                      aria-label="去哪打工"
                      value={String(cfg.preferCareerType || 0)}
                      onChange={(e) => apply({ preferCareerType: Number(e.target.value) })}
                      className="rounded-[9px] border border-[var(--line-subtle)] bg-[var(--bg-surface)] px-3 py-1.5 text-[13px] font-medium text-[var(--label-primary)] outline-none focus:border-[var(--tint-blue)]"
                    >
                      {careerOptions.map((o) => (
                        <option key={o.value} value={o.value}>
                          {o.value === '0' ? '自动' : o.label}
                        </option>
                      ))}
                      {cfg.preferCareerType > 0 &&
                        !careerOptions.some((o) => o.value === String(cfg.preferCareerType)) && (
                          <option value={String(cfg.preferCareerType)}>
                            职业 #{cfg.preferCareerType}
                          </option>
                        )}
                    </select>
                  </div>
                )}
              </div>
            )}

            {mode === 'only' && (
              <div className="flex items-center justify-between gap-2 rounded-[11px] bg-[var(--bg-sunken)] px-3 py-2.5">
                <span className="text-[12px] font-medium text-[var(--label-secondary)]">
                  刷哪个
                </span>
                {adventureCatalog.length > 0 ? (
                  <select
                    aria-label="刷哪个冒险"
                    value={
                      adventureCatalog.some((item) => item.name === cfg.preferAdventureName) ||
                      !cfg.preferAdventureName
                        ? cfg.preferAdventureName
                        : '__custom__'
                    }
                    onChange={(e) => {
                      const v = e.target.value;
                      if (v === '__custom__') return;
                      apply({ preferAdventureName: v });
                    }}
                    className="rounded-[9px] border border-[var(--line-subtle)] bg-[var(--bg-surface)] px-3 py-1.5 text-[13px] font-medium text-[var(--label-primary)] outline-none focus:border-[var(--tint-blue)]"
                  >
                    <option value="">自动</option>
                    {adventureCatalog.map((item) => (
                      <option key={item.name} value={item.name}>
                        {item.name} · {durationMinutes(item.durationMin)}
                      </option>
                    ))}
                    {cfg.preferAdventureName &&
                      !adventureCatalog.some((item) => item.name === cfg.preferAdventureName) && (
                        <option value="__custom__">{cfg.preferAdventureName}</option>
                      )}
                  </select>
                ) : (
                  <span className="text-[12px] text-[var(--label-tertiary)]">
                    {cfg.preferAdventureName || '自动（尚未拉取冒险目录）'}
                  </span>
                )}
              </div>
            )}

            {mode === 'custom' && (
              <div className="flex items-center justify-between rounded-[11px] bg-[var(--bg-sunken)] px-3.5 py-2.5 text-[12px] text-[var(--label-secondary)]">
                <span>
                  第 {(pet.scheduleRound ?? 0) + 1} 轮 · 共 {scheduleCfg.steps.length} 步
                </span>
                <button
                  type="button"
                  onClick={() => {
                    setScheduleEditing(true);
                    setDrawer('schedule');
                  }}
                  className="font-semibold text-[var(--tint-blue)] hover:underline"
                >
                  编辑排班
                </button>
              </div>
            )}
          </div>

          {/* 2 Clean iOS Settings Navigation Rows (Replaces all 7 scattered buttons) */}
          <div className="mt-5 divide-y divide-[var(--line-subtle)] overflow-hidden rounded-[12px] border border-[var(--line-subtle)] bg-[var(--bg-canvas)]/50">
            <button
              type="button"
              onClick={() => setDrawer(sparkUnpoked > 0 || alertCount === 0 ? 'spark' : 'diag')}
              className="flex w-full items-center gap-3 px-3.5 py-2.5 text-left transition-colors hover:bg-[var(--bg-hover)]"
            >
              <Flame className="h-4 w-4 shrink-0 text-[var(--tint-orange)]" />
              <span className="min-w-0 flex-1 text-[13px] font-medium text-[var(--label-primary)]">
                火花与诊断
              </span>
              <span className="tabular-nums text-[12px] text-[var(--label-secondary)]">
                {opsCount > 0 ? `${opsCount} 项待处理` : '全部正常'}
              </span>
              <ChevronRight className="h-4 w-4 shrink-0 text-[var(--label-tertiary)]" />
            </button>

            <button
              type="button"
              onClick={() => setDrawer('settings')}
              className="flex w-full items-center gap-3 px-3.5 py-2.5 text-left transition-colors hover:bg-[var(--bg-hover)]"
            >
              <SlidersHorizontal className="h-4 w-4 shrink-0 text-[var(--tint-blue)]" />
              <span className="min-w-0 flex-1 text-[13px] font-medium text-[var(--label-primary)]">
                高级设置与排班
              </span>
              <span className="text-[12px] text-[var(--label-secondary)]">策略与排班</span>
              <ChevronRight className="h-4 w-4 shrink-0 text-[var(--label-tertiary)]" />
            </button>
          </div>
        </section>

        {/* Right Card: Today's Performance Summary */}
        <section className="ui-surface flex flex-col justify-between p-5">
          <div>
            <div className="flex items-baseline justify-between gap-2">
              <div className="flex items-center gap-2">
                <h3 className="text-[14px] font-semibold text-[var(--label-primary)]">今日战绩</h3>
                {pet.fatigueMinutes >= 480 && <Badge tone="warning">学工已疲劳</Badge>}
              </div>
              <div
                className="tabular-nums text-[22px] font-semibold leading-none tracking-tight"
                style={{ color: heroTint }}
              >
                {earningsHero >= 0 ? '+' : '−'}
                {Math.abs(earningsHero)}{' '}
                <span className="text-[12px] font-normal text-[var(--label-secondary)]">
                  {heroLabel}
                </span>
              </div>
            </div>
            <p className="mt-1 text-[12px] text-[var(--label-secondary)]">
              {earningsMode !== 'gold' && `今日金币 ${goldDelta >= 0 ? '+' : '−'}${Math.abs(goldDelta)} · `}
              {pet.goldStart >= 0 ? `今早 ${Math.round(pet.goldStart)} 起步` : '从今日首次巡检起算'}
              {pet.windowEndAtMs > now ? ` · 窗口至 ${clock(pet.windowEndAtMs)}` : ''}
            </p>
            {earningsMode === 'gold' && goldCurve.length >= 2 && (() => {
              const t0 = goldCurve[0].atMs;
              const t1 = Math.max(t0 + 1, goldCurve[goldCurve.length - 1].atMs);
              const golds = goldCurve.map((p) => p.gold);
              const g0 = Math.min(...golds);
              const g1 = Math.max(g0 + 1, ...golds);
              const w = 240;
              const h = 44;
              const pad = 4;
              const pts = goldCurve.map((p) => ({
                x: pad + ((w - 2 * pad) * (p.atMs - t0)) / (t1 - t0),
                y: pad + (h - 2 * pad) * (1 - (p.gold - g0) / (g1 - g0)),
              }));
              const d = pts.reduce((acc, p, i) => {
                if (i === 0) return `M ${p.x.toFixed(1)} ${p.y.toFixed(1)}`;
                const prev = pts[i - 1];
                const mx = ((prev.x + p.x) / 2).toFixed(1);
                return `${acc} C ${mx} ${prev.y.toFixed(1)}, ${mx} ${p.y.toFixed(1)}, ${p.x.toFixed(1)} ${p.y.toFixed(1)}`;
              }, '');
              return (
                <div className="mt-2.5">
                  <svg
                    viewBox={`0 0 ${w} ${h}`}
                    className="h-11 w-full overflow-visible"
                    aria-label={`今日金币曲线，从 ${goldCurve[0].gold} 到 ${goldCurve[goldCurve.length - 1].gold}`}
                  >
                    <path d={d} fill="none" stroke={heroTint} strokeWidth="2" strokeLinecap="round" />
                  </svg>
                  <div className="mt-0.5 flex justify-between text-[11px] text-[var(--label-tertiary)]">
                    <span>{clock(t0)}</span>
                    <span>{clock(t1)}</span>
                  </div>
                </div>
              );
            })()}
            {rewardChips.length > 0 && (
              <div className="mt-2.5 flex flex-wrap gap-1.5">
                {rewardChips.slice(0, 8).map(([k, v]) => (
                  <span
                    key={k}
                    className="tabular-nums rounded-full bg-[var(--bg-sunken)] px-2.5 py-0.5 text-[12px] font-medium text-[var(--label-primary)]"
                  >
                    {k} {v >= 0 ? `+${v}` : v}
                  </span>
                ))}
              </div>
            )}

            <div className="mt-4 grid grid-cols-3 gap-2.5">
              {(
                [
                  { label: '学习', value: pet.todayStudy, tint: C.study, Icon: BookOpen },
                  { label: '打工', value: pet.todayWork, tint: C.work, Icon: Briefcase },
                  { label: '冒险', value: pet.todayAdventure, tint: C.adventure, Icon: Compass },
                ] as const
              ).map(({ label, value, tint, Icon }) => (
                <div key={label} className="rounded-[11px] bg-[var(--bg-sunken)] px-3 py-2.5">
                  <div className="flex items-center gap-1.5 text-[12px] text-[var(--label-secondary)]">
                    <Icon className="h-3.5 w-3.5" style={{ color: tint }} />
                    {label}
                  </div>
                  <div className="tabular-nums mt-1 text-[19px] font-semibold text-[var(--label-primary)]">
                    {value}
                    <span className="ml-0.5 text-[12px] font-normal text-[var(--label-secondary)]">
                      次
                    </span>
                  </div>
                </div>
              ))}
            </div>

            {(studyWorkMin > 0 || adventureMin > 0) && (
              <div className="mt-3.5">
                <div className="flex h-1.5 w-full overflow-hidden rounded-full bg-[var(--bg-sunken)]">
                  {studyWorkMin > 0 && (
                    <div
                      style={{
                        width: `${(studyWorkMin / busyTotal) * 100}%`,
                        backgroundColor: C.accent,
                      }}
                    />
                  )}
                  {adventureMin > 0 && (
                    <div
                      style={{
                        width: `${(adventureMin / busyTotal) * 100}%`,
                        backgroundColor: C.adventure,
                      }}
                    />
                  )}
                </div>
                <div className="mt-1.5 flex justify-between text-[12px] text-[var(--label-secondary)]">
                  <span>学工 {durationMinutes(studyWorkMin)}</span>
                  <span>冒险 {durationMinutes(adventureMin)}</span>
                </div>
              </div>
            )}
          </div>

          <div className="mt-4 space-y-2.5 border-t border-[var(--line-subtle)] pt-3.5 text-[12px] text-[var(--label-secondary)]">
            {(pet.strength > 0 || pet.intel > 0 || pet.charm > 0) && (
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span>
                  力量 <strong className="tabular-nums text-[var(--label-primary)]">{pet.strength}</strong>
                  {' · '}智力 <strong className="tabular-nums text-[var(--label-primary)]">{pet.intel}</strong>
                  {' · '}魅力 <strong className="tabular-nums text-[var(--label-primary)]">{pet.charm}</strong>
                </span>
                {pet.expCap > 0 && (
                  <span className="tabular-nums">
                    经验 {pet.expToday}/{pet.expCap}
                  </span>
                )}
              </div>
            )}

            {pet.yesterday && (() => {
              const yr = pet.yesterday;
              const yRw = normalizeRewards(yr.rewards ?? {});
              const yCharm = rewardTotal(yRw, '魅力');
              const yIntel = rewardTotal(yRw, '智力');
              const yStr = rewardTotal(yRw, '力量');
              const yPts = rewardTotal(yRw, '工分');
              return (
                <div className="space-y-1">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span>
                      昨日（{yr.day}）学{yr.study} · 打{yr.work} · 冒{yr.adventure}
                      {yr.pk > 0 ? ` · PK ${yr.pkWin}胜${yr.pkLoss}负` : ''}
                    </span>
                    <span
                      className="tabular-nums font-semibold"
                      style={{
                        color: yr.goldDelta >= 0 ? 'var(--tint-green-text)' : 'var(--tint-red-text)',
                      }}
                    >
                      {yr.goldDelta >= 0 ? '+' : '−'}
                      {Math.abs(yr.goldDelta)} 金币
                    </span>
                  </div>
                  <div className="tabular-nums flex flex-wrap gap-x-2.5 gap-y-0.5 text-[11px] text-[var(--label-tertiary)]">
                    <span>魅力 +{yCharm}</span>
                    <span>智力 +{yIntel}</span>
                    <span>力量 +{yStr}</span>
                    <span>工分 +{yPts}</span>
                  </div>
                </div>
              );
            })()}
          </div>
        </section>
      </div>

      {/* Tier 3: Collapsible Clean Timeline (with adjacent same-task grouping) */}
      <GroupedList
        title="今日动态"
        subtitle={
          pet.timeline.length > 0
            ? groupedTimeline.length < pet.timeline.length
              ? `共 ${pet.timeline.length} 条（已合并为 ${groupedTimeline.length} 组）`
              : `共 ${pet.timeline.length} 条记录`
            : undefined
        }
        trailing={
          groupedTimeline.length > 8 ? (
            <button
              type="button"
              onClick={() => setTimelineExpanded((v) => !v)}
              className="text-[12px] font-medium text-[var(--tint-blue)] hover:underline"
            >
              {timelineExpanded ? '收起' : `展开全部 (${groupedTimeline.length})`}
            </button>
          ) : undefined
        }
      >
        {visibleTimeline.length === 0 ? (
          <div className="px-5 py-8 text-center text-[13px] text-[var(--label-tertiary)]">
            今天还没有动态记录
          </div>
        ) : (
          <div className="py-1.5">
            {visibleTimeline.map((g, i) => {
              const e = g.head;
              const live =
                i === 0 &&
                pending != null &&
                pending.kind === e.kind &&
                (!e.name || e.name === pending.name) &&
                remainMs > 0;
              return (
                <TimelineRow
                  key={`${e.atMs}-${i}`}
                  event={e}
                  count={g.count}
                  totalSeconds={g.totalSeconds}
                  tailAtMs={g.tail.atMs}
                  live={live}
                  last={i === visibleTimeline.length - 1}
                />
              );
            })}
          </div>
        )}
      </GroupedList>

      {/* 2 Unified Multi-Tab Inspector Drawers */}
      <PetDrawerNavContext.Provider value={drawerNavNode}>
        <Suspense fallback={null}>
        {drawer === 'settings' && (
          <SettingsSheet
            pet={pet}
            onClose={() => setDrawer(null)}
            onOpenSpark={() => setDrawer('spark')}
            saving={applyMutation.isPending}
            onSave={(next) => {
              applyMutation.mutate(next);
            }}
            onRun={() => runMutation.mutate()}
            running={runMutation.isPending}
            onPause={pausePet}
            initialGroup={settingsGroup}
            onInitialGroupConsumed={() => setSettingsGroup(null)}
            saveError={
              applyMutation.error instanceof Error
                ? applyMutation.error.message
                : applyMutation.error
                  ? String(applyMutation.error)
                  : undefined
            }
          />
        )}

        {drawer === 'schedule' && (
          <ScheduleSheet
            pet={pet}
            onClose={() => setDrawer(null)}
            startEditing={scheduleEditing}
            onSaveSchedule={saveSchedule}
            onRefreshCatalog={refreshCatalog}
            onResetSchedule={resetSchedule}
          />
        )}

        {drawer === 'spark' && (
          <SparkSheet
            pet={pet}
            onClose={() => setDrawer(null)}
            onPoke={pokeSpark}
            onToggleBlacklist={toggleSparkBlacklist}
            onSetBlacklist={setSparkBlacklist}
            onChangeListMode={(sparkListMode) => apply({ sparkListMode })}
            onUpdateConfig={apply}
            onOpenFriendCache={() => setFriendCacheOpen(true)}
            onPokeMany={pokeSparkMany}
            onRefreshSparks={refreshSparks}
          />
        )}

        {drawer === 'diag' && (
          <DiagnosticsSheet
            pet={pet}
            onClose={() => setDrawer(null)}
            onUnblock={unblockPk}
            onDismissAlert={dismissAlert}
            onOpenPkSettings={() => {
              setSettingsGroup('PK');
              setDrawer('settings');
            }}
            onPkNow={async () => {
              await pkMutation.mutateAsync();
            }}
            pkPending={pkMutation.isPending}
            notifyGranted={notifyGranted}
            onEnableNotify={enableNotify}
          />
        )}
        </Suspense>
      </PetDrawerNavContext.Provider>

      {friendCacheOpen && (
        <Suspense fallback={null}>
        <FriendCacheSheet
          pet={pet}
          onClose={() => setFriendCacheOpen(false)}
          onSaved={() => queryClient.invalidateQueries({ queryKey: ['pet-friends', pet.uin] })}
        />
        </Suspense>
      )}

      {toast && (
        <div
          role="status"
          aria-live="polite"
          className="pointer-events-none fixed bottom-6 left-1/2 z-[70] -translate-x-1/2"
        >
          <div
            className="flex items-center gap-2 rounded-full border px-4 py-2 text-[13px] font-medium shadow-lg backdrop-blur-md"
            style={
              toast.tone === 'danger'
                ? { background: 'var(--tint-red)', borderColor: 'transparent', color: '#fff' }
                : {
                    background: 'var(--bg-elevated)',
                    borderColor: 'var(--line-strong)',
                    color: 'var(--label-primary)',
                  }
            }
          >
            {toast.tone !== 'danger' && (
              <span
                className="h-2 w-2 shrink-0 rounded-full"
                style={{
                  background: toast.tone === 'success' ? 'var(--tint-green)' : 'var(--tint-blue)',
                }}
              />
            )}
            <span>{toast.text}</span>
          </div>
        </div>
      )}
    </div>
  );
}
