import { useEffect, useMemo, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  BookOpen,
  Briefcase,
  Check,
  Coins,
  Compass,
  Droplets,
  Power,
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
  clock,
  countdown,
  durationMinutes,
  friendlyError,
  greeting,
  kindDoing,
  kindLabel,
  metric,
} from './pet/petUtils';
import {
  AlertStrip,
  PetGlyph,
  Ring,
  SectionLabel,
  Segmented,
  TimelineRow,
} from './pet/PetPrimitives';
import { SettingsSheet } from './pet/SettingsSheet';
import { DiagnosticsSheet } from './pet/DiagnosticsSheet';
import { ScheduleSheet } from './pet/ScheduleSheet';
import { SparkSheet } from './pet/SparkSheet';
import { AboutSheet, FriendCacheSheet } from './pet/ExtraSheets';

interface PetPanelProps {
  uin: string;
}

export function PetPanel({ uin }: PetPanelProps) {
  const queryClient = useQueryClient();
  const [now, setNow] = useState(Date.now());
  const [sheet, setSheet] = useState(() => new URLSearchParams(window.location.search).get('petSettings') === '1');
  const [diagOpen, setDiagOpen] = useState(() => new URLSearchParams(window.location.search).get('petDiag') === '1');
  const [scheduleOpen, setScheduleOpen] = useState(() => {
    const q = new URLSearchParams(window.location.search);
    return q.get('petSchedule') === '1' || q.get('petScheduleEdit') === '1';
  });
  const [scheduleEditing, setScheduleEditing] = useState(() => new URLSearchParams(window.location.search).get('petScheduleEdit') === '1');
  const [sparkOpen, setSparkOpen] = useState(() => new URLSearchParams(window.location.search).get('petSpark') === '1');
  const [friendCacheOpen, setFriendCacheOpen] = useState(false);
  const [aboutOpen, setAboutOpen] = useState(() => new URLSearchParams(window.location.search).get('petAbout') === '1');
  const [notifyGranted, setNotifyGranted] = useState(
    () => typeof Notification !== 'undefined' && Notification.permission === 'granted',
  );
  const notifiedRef = useRef<Set<string>>(
    new Set<string>(JSON.parse(localStorage.getItem('petNotified') ?? '[]')),
  );
  const [alertDismissed, setAlertDismissed] = useState(false);
  const [advName, setAdvName] = useState<string | null>(null);

  useEffect(() => {
    const t = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(t);
  }, []);

  const prevUin = useRef(uin);
  useEffect(() => {
    if (prevUin.current === uin) return;
    prevUin.current = uin;
    setSheet(false);
    setDiagOpen(false);
    setScheduleOpen(false);
    setScheduleEditing(false);
    setSparkOpen(false);
    setFriendCacheOpen(false);
    setAboutOpen(false);
    setAlertDismissed(false);
    setAdvName(null);
  }, [uin]);

  const petQuery = useQuery({
    queryKey: ['pet', uin],
    queryFn: () => api.petOverview(uin),
    enabled: Boolean(uin),
    refetchInterval: 8000,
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
      queryClient.setQueryData<PetOverviewDto>(['pet', uin], (prev) => (
        prev ? { ...prev, config: saved } : prev
      ));
    },
    onError: (_err, _config, ctx) => {
      if (ctx?.prev) queryClient.setQueryData(['pet', uin], ctx.prev);
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: ['pet', uin] }),
  });

  const runMutation = useMutation({
    mutationFn: () => api.petRun(uin),
    onSuccess: () => {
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
        countdown: null,
        narrative: null,
        placeholder: null,
      };
    }
    if (!pet.petId) {
      return {
        tint: C.warning,
        mood: 'WORRIED' as Mood,
        title: '还没读到宠物',
        subtitle: friendlyError(pet.lastError) || '账号可能还没开通 QQ 宠物；开通后会自动继续',
        progress: null,
        countdown: null,
        narrative: null,
        placeholder: null,
      };
    }
    if (pending) {
      const external = pending.external;
      return {
        tint: C.accent,
        mood: 'BUSY' as Mood,
        title: external ? '宠物外出中' : kindDoing(pending.kind),
        subtitle: external
          ? `${kindLabel(pending.kind)}${pending.name ? `「${pending.name}」` : ''} · 不是 Autoqqpet 开的，结束后接手`
          : (pending.name || kindLabel(pending.kind)),
        progress,
        countdown: remainMs > 0 ? countdown(remainMs) : null,
        narrative: external ? null : (pending.narrative || pet.lastAction || null),
        placeholder: external ? null : '叙事稍后更新…',
      };
    }
    if (!pet.online) {
      return {
        tint: C.warning,
        mood: 'WORRIED' as Mood,
        title: 'QQ 连不上服务器',
        subtitle: '恢复后自动接着干',
        progress: null,
        countdown: null,
        narrative: null,
        placeholder: null,
      };
    }
    const wake = pet.nextWakeAtMs;
    return {
      tint: C.accent,
      mood: 'AWAKE' as Mood,
      title: '稍作休息',
      subtitle: wake > now ? `下一次 ${clock(wake)} 醒来` : '正在安排下一件事',
      progress: null,
      countdown: wake > now ? countdown(wake - now) : null,
      narrative: null,
      placeholder: null,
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
          const reg = 'serviceWorker' in navigator ? await navigator.serviceWorker.getRegistration() : null;
          if (reg) {
            await reg.showNotification('QQ 宠物 · 提醒', { body: a.text, tag: a.id, icon: '/icon.svg' });
          } else {
            new Notification('QQ 宠物 · 提醒', { body: a.text, tag: a.id });
          }
        } catch {
          // 浏览器拒绝/不支持时静默；站内提醒仍然可见。
        }
      })();
    }
    localStorage.setItem('petNotified', JSON.stringify([...notifiedRef.current].slice(-200)));
  }, [pet?.alerts, notifyGranted]);

  if (petQuery.isLoading) {
    return (
      <div className="aevum -mx-5 -my-6 flex min-h-[320px] items-center justify-center px-5 py-6 lg:-mx-8" style={{ color: C.muted }}>
        <RefreshCw className="mr-2 h-4 w-4 animate-spin" /> 正在读取宠物面板…
      </div>
    );
  }

  if (petQuery.error || !pet || !look) {
    return (
      <div className="aevum -mx-5 -my-6 min-h-[320px] px-5 py-6 lg:-mx-8">
        <div className="aev-card p-6 text-[13px]" style={{ color: C.muted }}>
          宠物模块不可用：{petQuery.error instanceof Error ? petQuery.error.message : '未知错误'}
        </div>
      </div>
    );
  }

  const cfg = pet.config;
  const scheduleCfg = cfg.schedule ?? { enabled: false, wrap: 'loop', steps: [], rules: [] };
  const pending = pet.pending;
  const customSchedule = scheduleCfg.enabled && scheduleCfg.steps.some((s) => s.enabled);
  const onlyAdventure = !customSchedule && !cfg.workEnabled && !cfg.studyEnabled && cfg.adventureEnabled;
  const mode: 'auto' | 'only' | 'custom' = customSchedule ? 'custom' : onlyAdventure ? 'only' : 'auto';
  const goalKey = cfg.goal === 'POINTS' ? 'points' : cfg.goal === 'ATTR' ? 'attr' : 'gold';
  const attr = cfg.balancedStudy ? '均衡' : cfg.studyAttr || '任意';
  const name = pet.petName || pet.nickname || greeting();
  const remainMs = pending ? Math.max(0, pending.expectedEndAtMs - now) : 0;
  const advValue = advName ?? cfg.preferAdventureName;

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
    await api.petDismissAlert(pet.uin, id);
    await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
  };
  const pokeSpark = async (target: string) => {
    await api.petPokeSpark(pet.uin, target);
    await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
  };
  const pausePet = async (minutes: number) => {
    await api.petPause(pet.uin, minutes, minutes === 0 ? '' : '手动暂停');
    await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
  };
  const pokeSparkMany = async (uins: string[]) => {
    if (uins.length === 0) return;
    await api.petPokeSparkBatch(pet.uin, uins);
    await queryClient.invalidateQueries({ queryKey: ['pet', pet.uin] });
  };
  const toggleSparkBlacklist = (uin: string, blocked: boolean) => {
    const list = pet.config.sparkBlacklist ?? [];
    apply({ sparkBlacklist: blocked ? [...new Set([...list, uin])] : list.filter((u) => u !== uin) });
  };
  const setSparkBlacklist = (list: string[]) => {
    apply({ sparkBlacklist: [...new Set(list.map((x) => x.trim()).filter(Boolean))].slice(0, 500) });
  };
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

  const modeOptions = [
    { key: 'auto' as const, label: '最优调度' },
    { key: 'only' as const, label: '只冒险' },
    { key: 'custom' as const, label: '排班', disabled: scheduleCfg.steps.length === 0 },
  ];
  const modeDetail =
    mode === 'custom'
      ? '按你排好的顺序做，做完一步进下一步。'
      : mode === 'only'
        ? '不学习、不打工，只刷冒险；刷哪个在下面选。'
        : '按下面选的目标算出今天的最优安排，每做完一趟重新算。';

  const goalOptions = [
    { key: 'gold' as const, label: '金币优先' },
    { key: 'points' as const, label: '工分优先' },
    { key: 'attr' as const, label: '属性优先' },
  ];
  const goalDetail =
    goalKey === 'gold'
      ? '今天以攒金币为主，冒险金币也算在内。'
      : goalKey === 'points'
        ? '今天以攒工分为主，但最终金币不能比早上少；按当时折扣算净亏钱的工不排。'
        : '今天以练属性为主，但最终金币不能比早上少。';

  let alert: { tint: string; title: string; body: string; actionLabel?: string; onAction?: () => void } | null = null;
  if (!cfg.enabled) {
    alert = {
      tint: C.rest,
      title: '托管已暂停',
      body: '开启后它会按下面的方式自己干活。',
      actionLabel: '开启托管',
      onAction: () => apply({ enabled: true }),
    };
  } else if (pending?.external === true && !alertDismissed) {
    alert = {
      tint: C.care,
      title: '疑似被好友雇佣',
      body: `${pending.kindCn}「${pending.name || pending.storyId.slice(0, 12)}」正在外面，结束后服务端会接手。`,
      actionLabel: '知道了',
      onAction: () => setAlertDismissed(true),
    };
  } else if ((pet.alerts ?? []).length > 0 && !alertDismissed) {
    const first = pet.alerts[0];
    alert = {
      tint: first.level === 'action' ? C.warning : C.accent,
      title: '提醒',
      body: first.text,
      actionLabel: '查看',
      onAction: () => setDiagOpen(true),
    };
  } else if (pet.lastError && !alertDismissed) {
    alert = {
      tint: C.danger,
      title: '需要你看一眼',
      body: friendlyError(pet.lastError),
      actionLabel: '划掉',
      onAction: () => setAlertDismissed(true),
    };
  } else if (!pet.online) {
    alert = {
      tint: C.warning,
      title: 'QQ 连不上服务器',
      body: '长连接未就绪。若已过登录时效，请在账号页重新登录。',
      actionLabel: '刷新',
      onAction: () => petQuery.refetch(),
    };
  }

  const metrics = [
    { key: 'hunger', label: '体力', value: pet.hunger, max: 100, tint: C.work, Icon: Zap, unit: '' },
    { key: 'clean', label: '清洁', value: pet.clean, max: 100, tint: C.adventure, Icon: Droplets, unit: '' },
    { key: 'feel', label: '心情', value: pet.feel, max: 100, tint: C.care, Icon: Smile, unit: '' },
    { key: 'gold', label: '金币', value: pet.gold, max: null, tint: C.warning, Icon: Coins, unit: '' },
    { key: 'total', label: '综合', value: pet.total, max: null, tint: C.accent, Icon: Sparkles, unit: '' },
  ] as const;

  const sparkUnpoked = (pet.sparkRoster ?? []).filter(
    (s) => !s.pokedToday && !(pet.config.sparkBlacklist ?? []).includes(s.uin),
  ).length;
  const hasSnapshot = pet.petId !== '';
  const studyWorkMin = (pet.minutes.study ?? 0) + (pet.minutes.work ?? 0);
  const adventureMin = pet.minutes.adventure ?? 0;
  const busyTotal = Math.max(1, studyWorkMin + adventureMin);
  const rewards = Object.entries(pet.rewards);
  const earningsHero =
    goalKey === 'gold'
      ? Math.round(pet.gold - pet.goldStart)
      : goalKey === 'points'
        ? rewards.filter(([k]) => k.includes('工分')).reduce((a, [, v]) => a + v, 0)
        : rewards.filter(([k]) => ['力量', '智力', '魅力'].includes(k)).reduce((a, [, v]) => a + v, 0);
  const heroLabel = goalKey === 'gold' ? '金币' : goalKey === 'points' ? '工分' : attr === '均衡' ? '属性' : attr;

  const timeline = [...pet.timeline].reverse().slice(0, 30);

  return (
    <div className="aevum -mx-5 -my-6 min-h-full px-5 py-5 lg:-mx-8">
      <div className="mx-auto w-full max-w-[600px]">
        {/* 顶部 */}
        <div className="flex min-h-[56px] items-center justify-between">
          <div>
            <div className="aev-section-label" style={{ padding: 0 }}>
              AUTOQQPET
            </div>
            <div className="mt-0.5 text-[17px] font-semibold leading-6" style={{ color: C.ink }}>
              {name}
            </div>
          </div>
          <div className="flex items-center gap-1">
            <button type="button" onClick={() => { setScheduleEditing(false); setScheduleOpen(true); }} className="rounded-full px-2.5 py-2 text-[12px]" style={{ background: C.sunken, color: C.ink }}>
              排班
            </button>
            <button type="button" onClick={() => setSparkOpen(true)} className="rounded-full px-2.5 py-2 text-[12px]" style={{ background: C.sunken, color: C.ink }}>
              火花
            </button>
            <button type="button" onClick={() => setAboutOpen(true)} className="rounded-full px-2.5 py-2 text-[12px]" style={{ background: C.sunken, color: C.ink }}>
              关于
            </button>
            <button
              type="button"
              onClick={() => setSheet(true)}
              className="grid h-11 w-11 place-items-center rounded-full"
              style={{ background: C.sunken, color: C.ink }}
              aria-label="设置"
            >
              <SlidersHorizontal className="h-[18px] w-[18px]" />
            </button>
          </div>
        </div>

        {/* 舞台 */}
        <div className="aev-stage mt-4">
          <div className="relative flex h-[250px] items-center justify-center">
            <div
              className="aev-glow absolute h-[280px] w-[280px] rounded-full"
              style={{ background: `radial-gradient(circle, color-mix(in srgb, ${look.tint} 22%, transparent) 0%, transparent 68%)` }}
            />
            <Ring progress={look.progress} tint={look.tint} />
            <PetGlyph mood={look.mood} tint={look.tint} />
          </div>
          <div className="text-center">
            <h2 className="text-[30px] font-bold leading-[38px]" style={{ color: C.ink }}>
              {look.title}
            </h2>
            <p className="mx-auto mt-1 max-w-[460px] text-[15px] leading-[22px]" style={{ color: C.muted }}>
              {look.subtitle}
            </p>
            {look.narrative ? (
              <p className="mx-auto mt-2 max-w-[460px] px-4 text-[13px] italic leading-5" style={{ color: look.tint }}>
                “{look.narrative}”
              </p>
            ) : look.placeholder ? (
              <p className="mt-2 px-4 text-[13px] italic" style={{ color: C.faint }}>
                {look.placeholder}
              </p>
            ) : null}
            {look.countdown && (
              <div className="aev-tnum mt-3 text-[44px] font-semibold leading-[48px]" style={{ color: look.tint }}>
                {look.countdown}
              </div>
            )}
          </div>

          <div className="mt-4 flex items-center gap-2 rounded-2xl px-3 py-2" style={{ background: C.sunken }}>
            <span
              className="h-2 w-2 shrink-0 rounded-full"
              style={{
                background: cfg.enabled && pet.online ? C.success : cfg.enabled ? C.warning : C.rest,
                boxShadow: `0 0 0 4px color-mix(in srgb, ${cfg.enabled && pet.online ? C.success : cfg.enabled ? C.warning : C.rest} 18%, transparent)`,
              }}
            />
            <span className="min-w-0 flex-1 truncate text-[13px]" style={{ color: C.muted }}>
              {pet.online ? '长连接在线' : '长连接离线'}
              {pet.scheduler.running ? ' · 调度运行中' : ' · 调度已停'}
              {pet.nextWakeAtMs > now ? ` · 下次 ${clock(pet.nextWakeAtMs)}` : ''}
            </span>
            <button type="button" onClick={() => setDiagOpen(true)} className="text-[13px] font-medium" style={{ color: C.accent }}>
              诊断
            </button>
          </div>
        </div>

        <SectionLabel>快捷操作</SectionLabel>
        <div className="grid grid-cols-3 gap-2">
          <button
            type="button"
            onClick={() => setSparkOpen(true)}
            className="rounded-[20px] px-3 py-3 text-left"
            style={{ background: C.surface, border: `1px solid ${C.line}` }}
          >
            <span className="block text-[13px] font-medium">火花补踩</span>
            <span className="mt-0.5 block text-[11px]" style={{ color: C.muted }}>
              {sparkUnpoked > 0 ? `${sparkUnpoked} 人待补` : '已全部完成'}
            </span>
          </button>
          <button
            type="button"
            onClick={() => setDiagOpen(true)}
            className="rounded-[20px] px-3 py-3 text-left"
            style={{ background: C.surface, border: `1px solid ${C.line}` }}
          >
            <span className="block text-[13px] font-medium">PK 拉黑</span>
            <span className="mt-0.5 block text-[11px]" style={{ color: C.muted }}>
              {(pet.pkExcludedUins ?? []).length > 0 ? `${pet.pkExcludedUins.length} 人可解除` : '暂无拉黑'}
            </span>
          </button>
          <button
            type="button"
            onClick={() => setDiagOpen(true)}
            className="rounded-[20px] px-3 py-3 text-left"
            style={{ background: C.surface, border: `1px solid ${C.line}` }}
          >
            <span className="block text-[13px] font-medium">提醒</span>
            <span className="mt-0.5 block text-[11px]" style={{ color: C.muted }}>
              {(pet.alerts ?? []).length > 0 ? `${pet.alerts.length} 条待看` : '暂无提醒'}
            </span>
          </button>
        </div>

        {alert && (
          <AlertStrip
            tint={alert.tint}
            title={alert.title}
            body={alert.body}
            actionLabel={alert.actionLabel}
            onAction={alert.onAction}
          />
        )}

        {/* 托管总开关 */}
        <button
          type="button"
          onClick={() => apply({ enabled: !cfg.enabled })}
          disabled={applyMutation.isPending}
          className="mt-4 flex min-h-[72px] w-full items-center gap-3 rounded-[28px] p-3 text-left"
          style={{
            background: cfg.enabled ? C.accent : C.surface,
            border: `1px solid ${cfg.enabled ? 'transparent' : C.line}`,
            color: cfg.enabled ? 'var(--aev-on-accent)' : C.ink,
          }}
          aria-pressed={cfg.enabled}
        >
          <span className="min-w-0 flex-1 px-2">
            <span className="block text-[17px] font-semibold">{cfg.enabled ? '托管中' : '开启托管'}</span>
            <span className="mt-0.5 block text-[13px] opacity-80">
              {cfg.enabled ? '服务端按下面的方式自己干活' : '它会按下面的方式自己干活'}
            </span>
          </span>
          <span
            className="grid h-12 w-12 shrink-0 place-items-center rounded-full"
            style={{
              background: cfg.enabled ? 'var(--aev-on-accent)' : C.accent,
              color: cfg.enabled ? C.accent : 'var(--aev-on-accent)',
            }}
          >
            {cfg.enabled ? <Check className="h-5 w-5" /> : <Power className="h-5 w-5" />}
          </span>
        </button>

        {/* 怎么干活 */}
        <SectionLabel>怎么干活</SectionLabel>
        <Segmented
          options={modeOptions}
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
                    workEnabled: false,
                    studyEnabled: false,
                    adventureEnabled: true,
                  }
                : {
                    schedule: { ...scheduleCfg, enabled: false },
                    workEnabled: true,
                    studyEnabled: true,
                    adventureEnabled: true,
                  },
            );
          }}
        />
        <div className="px-1 pt-2 text-[13px] leading-5" style={{ color: C.muted }}>
          {modeDetail}
        </div>
        {scheduleCfg.steps.length === 0 && (
          <div className="px-1 pt-1 text-[12px]" style={{ color: C.faint }}>
            还没有排班步骤：在设置 → 排班里添加。
          </div>
        )}

        {/* 目标/属性/冒险 */}
        {mode === 'auto' ? (
          <>
            <SectionLabel>优先什么</SectionLabel>
            <Segmented
              options={goalOptions}
              value={goalKey as 'gold' | 'points' | 'attr'}
              onChange={(v) => apply({ goal: v === 'points' ? 'POINTS' : v === 'attr' ? 'ATTR' : 'GOLD' })}
            />
            <div className="px-1 pt-2 text-[13px] leading-5" style={{ color: C.muted }}>
              {goalDetail}
            </div>
            {goalKey === 'attr' && (
              <>
                <SectionLabel>练什么</SectionLabel>
                <Segmented
                  options={[
                    { key: '任意', label: '任意' },
                    { key: '力量', label: '力量' },
                    { key: '智力', label: '智力' },
                    { key: '魅力', label: '魅力' },
                    { key: '均衡', label: '均衡' },
                  ]}
                  value={attr}
                  onChange={(v) =>
                    apply({
                      balancedStudy: v === '均衡',
                      studyAttr: v === '均衡' || v === '任意' ? '' : v,
                    })
                  }
                />
              </>
            )}
          </>
        ) : mode === 'only' ? (
          <>
            <SectionLabel>刷哪个</SectionLabel>
            <div className="flex gap-2">
              <input
                className="aev-input"
                value={advValue}
                placeholder="自动（留空）"
                onChange={(e) => setAdvName(e.target.value)}
                onBlur={() => {
                  if (advValue !== cfg.preferAdventureName) apply({ preferAdventureName: advValue.trim() });
                }}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') {
                    apply({ preferAdventureName: advValue.trim() });
                    (e.target as HTMLInputElement).blur();
                  }
                }}
              />
            </div>
          </>
        ) : (
          <>
            <SectionLabel trailing={<button type="button" onClick={() => { setScheduleEditing(true); setScheduleOpen(true); }} className="text-[13px]" style={{ color: C.accent }}>编辑排班</button>}>
              排班
            </SectionLabel>
            <div className="aev-card px-4 py-2">
              {scheduleCfg.steps.map((step, i) => {
                const count = (pet.scheduleStepCount ?? {})[step.id] ?? 0;
                const mins = (pet.scheduleStepMinutes ?? {})[step.id] ?? 0;
                const active = i === (pet.scheduleCursor ?? 0) && !pet.scheduleFinished;
                const goalText = step.goal === 'minutes' ? `${step.n} 分钟` : step.goal === 'forever' ? '无限' : `${step.n} 次`;
                return (
                  <div key={step.id} className="flex items-center gap-2 border-b py-2.5 last:border-b-0" style={{ borderColor: C.line, opacity: step.enabled ? 1 : 0.45 }}>
                    <span className="aev-tnum w-5 text-[12px]" style={{ color: C.muted }}>{i + 1}</span>
                    <span className="text-[14px] font-medium">{kindLabel(step.kind)}</span>
                    <span className="min-w-0 flex-1 truncate text-[12px]" style={{ color: C.muted }}>
                      {goalText} · 已 {count} 次 / {mins} 分
                    </span>
                    {active && (
                      <span className="aev-pill" style={{ background: `color-mix(in srgb, ${C.accent} 14%, transparent)`, color: C.accent }}>
                        当前
                      </span>
                    )}
                    {pet.scheduleFinished && i === 0 && (
                      <span className="aev-pill" style={{ background: C.sunken, color: C.muted }}>已结束</span>
                    )}
                  </div>
                );
              })}
            </div>
            <div className="px-1 pt-2 text-[13px]" style={{ color: C.muted }}>
              第 {(pet.scheduleRound ?? 0) + 1} 轮 · {pet.scheduleFinished ? '今日已结束' : '按顺序执行'}
            </div>
          </>
        )}

        {/* 宠物数值 */}
        <SectionLabel trailing={<span className="text-[13px]" style={{ color: C.muted }}>{pet.day}</span>}>宠物</SectionLabel>
        <div className="grid grid-cols-2 gap-2">
          {metrics.map(({ key, label, value, max, tint, Icon, unit }) => (
            <div key={key} className="rounded-[22px] px-4 py-3.5" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
              <div className="flex items-center gap-1.5">
                <Icon className="h-4 w-4" style={{ color: tint }} />
                <span className="text-[13px]" style={{ color: C.muted }}>
                  {label}
                </span>
              </div>
              <div className="aev-tnum mt-1.5 text-[24px] font-semibold leading-7" style={{ color: C.ink }}>
                {hasSnapshot ? metric(value) : '—'}
                {hasSnapshot ? unit : ''}
              </div>
              {max != null && hasSnapshot && (
                <div className="mt-2 h-1 w-full overflow-hidden rounded-full" style={{ background: C.sunken }}>
                  <div className="h-full rounded-full" style={{ width: `${Math.max(0, Math.min(100, value))}%`, background: tint }} />
                </div>
              )}
            </div>
          ))}
        </div>

        {/* 属性与经验 */}
        {(pet.strength > 0 || pet.intel > 0 || pet.charm > 0 || pet.expCap > 0) && (
          <>
            <SectionLabel trailing={<span className="text-[13px]" style={{ color: C.muted }}>战力 {pet.strength + pet.intel + pet.charm}</span>}>
              属性与经验
            </SectionLabel>
            <div className="aev-card px-4 py-4">
              <div className="grid grid-cols-4 gap-2">
                {[
                  ['力量', pet.strength, C.study],
                  ['智力', pet.intel, C.accent],
                  ['魅力', pet.charm, C.care],
                  ['战力', pet.strength + pet.intel + pet.charm, C.warning],
                ].map(([label, value, tint]) => (
                  <div key={String(label)} className="rounded-2xl px-2 py-2.5 text-center" style={{ background: C.sunken }}>
                    <div className="text-[11px] font-medium" style={{ color: C.muted }}>
                      {label}
                    </div>
                    <div className="aev-tnum mt-0.5 text-[15px] font-semibold" style={{ color: String(tint) }}>
                      {value}
                    </div>
                  </div>
                ))}
              </div>
              {pet.expCap > 0 && (
                <div className="mt-4">
                  <div className="flex items-end justify-between">
                    <span className="text-[13px]" style={{ color: C.muted }}>
                      今日经验
                    </span>
                    <span className="aev-tnum text-[15px] font-semibold">
                      {pet.expToday} / {pet.expCap}
                    </span>
                  </div>
                  <div className="mt-2 h-1.5 w-full overflow-hidden rounded-full" style={{ background: C.sunken }}>
                    <div
                      className="h-full rounded-full"
                      style={{ width: `${Math.max(0, Math.min(100, (pet.expToday / pet.expCap) * 100))}%`, background: C.accent }}
                    />
                  </div>
                </div>
              )}
            </div>
          </>
        )}

        {/* 今日收益 */}
        {(pet.goldStart > 0 || rewards.length > 0) && (
          <>
            <SectionLabel trailing={<span className="text-[13px]" style={{ color: C.muted }}>现有 {Math.round(pet.gold)} 金币</span>}>
              今日收益
            </SectionLabel>
            <div className="aev-card px-4 py-4">
              <div className="flex items-end gap-1">
                <span className="text-[44px] font-semibold leading-[48px]" style={{ color: earningsHero >= 0 ? C.success : C.danger }}>
                  {earningsHero >= 0 ? '+' : '−'}
                </span>
                <span className="aev-tnum text-[44px] font-semibold leading-[48px]" style={{ color: earningsHero >= 0 ? C.success : C.danger }}>
                  {Math.abs(earningsHero)}
                </span>
                <span className="pb-2 text-[13px]" style={{ color: C.muted }}>
                  {heroLabel}
                </span>
              </div>
              <div className="mt-1 text-[13px]" style={{ color: C.muted }}>
                {pet.goldStart > 0 ? `今早 ${Math.round(pet.goldStart)} 起步` : '从今天第一次心跳算起'}
              </div>
              {rewards.filter(([k]) => !['心情', '体力', '清洁', '心情值', '体力值', '清洁值'].includes(k)).length > 0 && (
                <div className="mt-3 flex flex-wrap gap-1.5">
                  {rewards
                    .filter(([k]) => !['心情', '体力', '清洁', '心情值', '体力值', '清洁值'].includes(k))
                    .map(([k, v]) => (
                      <span key={k} className="aev-pill" style={{ background: C.sunken, color: C.ink }}>
                        {k} <span className="aev-tnum">+{v}</span>
                      </span>
                    ))}
                </div>
              )}
            </div>
          </>
        )}

        {/* 今天 */}
        <SectionLabel trailing={pet.fatigueMinutes >= 480 ? <span className="aev-pill" style={{ background: `color-mix(in srgb, ${C.care} 14%, transparent)`, color: C.care }}>学工已疲劳</span> : undefined}>
          今天
        </SectionLabel>
        <div className="aev-card px-4 py-4">
          <div className="grid grid-cols-3 gap-2">
            {([
              { label: '学习', value: pet.todayStudy, tint: C.study, Icon: BookOpen },
              { label: '打工', value: pet.todayWork, tint: C.work, Icon: Briefcase },
              { label: '冒险', value: pet.todayAdventure, tint: C.adventure, Icon: Compass },
            ] as const).map(({ label, value, tint, Icon }) => (
              <div key={label}>
                <div className="flex items-center gap-1">
                  <Icon className="h-[15px] w-[15px]" style={{ color: tint }} />
                  <span className="text-[13px]" style={{ color: C.muted }}>
                    {label}
                  </span>
                </div>
                <div className="aev-tnum mt-1 text-[24px] font-semibold leading-7" style={{ color: C.ink }}>
                  {value}
                  <span className="ml-0.5 text-[13px] font-normal" style={{ color: C.muted }}>
                    次
                  </span>
                </div>
              </div>
            ))}
          </div>
          <div className="mt-4">
            {studyWorkMin <= 0 && adventureMin <= 0 ? (
              <div className="text-[13px]" style={{ color: C.muted }}>
                今天还没有完成的任务
              </div>
            ) : (
              <>
                <div className="flex h-2 w-full overflow-hidden rounded-full" style={{ background: C.sunken }}>
                  {studyWorkMin > 0 && <div style={{ width: `${(studyWorkMin / busyTotal) * 100}%`, background: C.accent }} />}
                  {adventureMin > 0 && <div style={{ width: `${(adventureMin / busyTotal) * 100}%`, background: C.adventure }} />}
                </div>
                <div className="mt-2 flex justify-between text-[13px]" style={{ color: C.muted }}>
                  <span>学工 {durationMinutes(studyWorkMin)}</span>
                  <span>冒险 {durationMinutes(adventureMin)}</span>
                </div>
              </>
            )}
          </div>
        </div>

        {/* 昨日 */}
        {pet.yesterday && (
          <>
            <SectionLabel trailing={<span className="text-[13px]" style={{ color: C.muted }}>{pet.yesterday.day}</span>}>昨日</SectionLabel>
            <div className="aev-card px-4 py-4">
              <div className="flex items-end justify-between gap-2">
                <div className="text-[15px] font-semibold">{pet.yesterday.summary || '昨天在休息'}</div>
                <div className="aev-tnum text-[15px] font-semibold" style={{ color: pet.yesterday.goldDelta >= 0 ? C.success : C.danger }}>
                  {pet.yesterday.goldDelta >= 0 ? '+' : ''}{pet.yesterday.goldDelta} 金币
                </div>
              </div>
              <div className="mt-1 text-[13px]" style={{ color: C.muted }}>
                学习 {pet.yesterday.study} 次 · 打工 {pet.yesterday.work} 次 · 冒险 {pet.yesterday.adventure} 次
                {pet.yesterday.pk > 0 ? ` · PK ${pet.yesterday.pkWin}胜${pet.yesterday.pkLoss}负` : ''}
              </div>
            </div>
          </>
        )}

        {/* 时间线 */}
        <SectionLabel>时间线</SectionLabel>
        <div className="aev-card overflow-hidden py-2">
          {timeline.length === 0 ? (
            <div className="flex flex-col items-center px-4 py-8">
              <PetGlyph mood="SLEEP" tint={C.faint} size={84} />
              <div className="mt-2 text-[15px] font-semibold">今天还没开工</div>
              <div className="text-[13px]" style={{ color: C.muted }}>
                开工后每一件事都会记在这里。
              </div>
            </div>
          ) : (
            timeline.map((e, i) => {
              const live =
                i === 0 &&
                pending != null &&
                pending.kind === e.kind &&
                (!e.name || e.name === pending.name) &&
                remainMs > 0;
              return <TimelineRow key={`${e.atMs}-${i}`} event={e} live={live} last={i === timeline.length - 1} />;
            })
          )}
        </div>

        <div className="pb-8 pt-10 text-center text-[13px]" style={{ color: C.muted }}>
          Autoqqpet · 协议迁移版
        </div>
      </div>

      {scheduleOpen && (
        <ScheduleSheet
          pet={pet}
          onClose={() => setScheduleOpen(false)}
          startEditing={scheduleEditing}
          onSaveSchedule={saveSchedule}
          onRefreshCatalog={refreshCatalog}
        />
      )}
      {friendCacheOpen && (
        <FriendCacheSheet
          pet={pet}
          onClose={() => setFriendCacheOpen(false)}
          onSaved={() => queryClient.invalidateQueries({ queryKey: ['pet-friends', pet.uin] })}
        />
      )}
      {sparkOpen && (
        <SparkSheet
          pet={pet}
          onClose={() => setSparkOpen(false)}
          onPoke={pokeSpark}
          onToggleBlacklist={toggleSparkBlacklist}
          onSetBlacklist={setSparkBlacklist}
          onOpenFriendCache={() => setFriendCacheOpen(true)}
          onPokeMany={pokeSparkMany}
        />
      )}
      {aboutOpen && (
        <AboutSheet
          pet={pet}
          onClose={() => setAboutOpen(false)}
          notifyGranted={notifyGranted}
          onEnableNotify={enableNotify}
          onPause={pausePet}
        />
      )}

      {diagOpen && (
        <DiagnosticsSheet
          pet={pet}
          onClose={() => setDiagOpen(false)}
          onUnblock={unblockPk}
          onDismissAlert={dismissAlert}
          notifyGranted={notifyGranted}
          onEnableNotify={enableNotify}
        />
      )}

      {sheet && (
        <SettingsSheet
          pet={pet}
          onClose={() => setSheet(false)}
          saving={applyMutation.isPending}
          onSave={(next) => {
            applyMutation.mutate(next, { onSuccess: () => setSheet(false) });
          }}
          onRun={() => runMutation.mutate()}
          running={runMutation.isPending}
          saveError={applyMutation.error instanceof Error ? applyMutation.error.message : applyMutation.error ? String(applyMutation.error) : undefined}
          onRefreshCatalog={refreshCatalog}
        />
      )}
    </div>
  );
}
