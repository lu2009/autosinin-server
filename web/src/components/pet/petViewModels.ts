import type { PetConfigDto, PetOverviewDto } from '../../api';
import {
  C,
  clock,
  employedSubtitle,
  friendlyError,
  isNarrative,
  kindDoing,
  kindLabel,
  resolveAlertActions,
  type AlertActionBtn,
  type Mood,
} from './petUtils';

export interface PetLookModel {
  tint: string;
  mood: Mood;
  title: string;
  subtitle: string;
  progress: number | null;
  showRing: boolean;
  countdownTargetMs: number | null;
  narrative: string | null;
  narrativePlaceholder: string | null;
}

export interface PetAlertBannerModel {
  tint: string;
  title: string;
  body: string;
  actionLabel?: string;
  onAction?: () => void;
  secondaryActionLabel?: string;
  onSecondaryAction?: () => void;
  onDismiss?: () => void;
}

export type PetModeKey = 'auto' | 'only' | 'custom';
export type PetGoalKey = 'gold' | 'points' | 'attr';

export function derivePetMode(cfg: PetConfigDto): PetModeKey {
  const scheduleCfg = cfg.schedule ?? { enabled: false, wrap: 'loop', steps: [], rules: [] };
  const customSchedule = scheduleCfg.enabled && scheduleCfg.steps.some((s) => s.enabled);
  if (customSchedule) return 'custom';
  const onlyAdventure =
    cfg.advMode === 'only' || (!cfg.workEnabled && !cfg.studyEnabled && cfg.adventureEnabled);
  return onlyAdventure ? 'only' : 'auto';
}

export function derivePetGoalKey(cfg: PetConfigDto): PetGoalKey {
  if (cfg.goal === 'POINTS') return 'points';
  if (cfg.goal === 'ATTR') return 'attr';
  return 'gold';
}

export function derivePetAttr(cfg: PetConfigDto): string {
  return cfg.balancedStudy ? '均衡' : cfg.studyAttr || '任意';
}

export function derivePetLook(pet: PetOverviewDto, now: number): PetLookModel {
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
      mood: 'SLEEP',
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
      mood: 'SLEEP',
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
      mood: 'WORRIED',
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
        mood: 'BUSY',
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
      mood: 'BUSY',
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
      mood: 'WORRIED',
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
    mood: 'AWAKE',
    title: '稍作休息',
    subtitle: wake > now ? `下一次 ${clock(wake)} 醒来` : '正在安排下一件事',
    progress: null,
    showRing: wake <= now,
    countdownTargetMs: wake > now ? wake : null,
    narrative: null,
    narrativePlaceholder: null,
  };
}

export function derivePetAlert({
  pet,
  now,
  alertDismissed,
  dismissedError,
  onResumePause,
  onRunAlertAction,
  onDismissAlert,
  onRecall,
  onDismissExternalAlert,
  onDismissLastError,
}: {
  pet: PetOverviewDto;
  now: number;
  alertDismissed: boolean;
  dismissedError: string;
  onResumePause: () => void;
  onRunAlertAction: (btn: AlertActionBtn, alertId: string) => void;
  onDismissAlert: (alertId: string) => void;
  onRecall: () => void;
  onDismissExternalAlert: () => void;
  onDismissLastError: (errText: string) => void;
}): PetAlertBannerModel | null {
  const alertCount = (pet.alerts ?? []).length;
  const pending = pet.pending;

  if (pet.pausedUntilMs > now) {
    return {
      tint: C.warning,
      title: `已手动暂停至 ${clock(pet.pausedUntilMs)}`,
      body: pet.pauseReason
        ? `原因：${pet.pauseReason}。到期后自动恢复，也可随时提前恢复。`
        : '到期后自动恢复，也可随时提前恢复。',
      actionLabel: '立即恢复',
      onAction: onResumePause,
    };
  }
  if (alertCount > 0) {
    const first = pet.alerts[0];
    const ui = resolveAlertActions(first);
    return {
      tint: first.level === 'action' ? C.warning : C.accent,
      title: ui.title,
      body: first.text,
      actionLabel: ui.primary.label,
      onAction: () => onRunAlertAction(ui.primary, first.id),
      secondaryActionLabel: ui.secondary?.label,
      onSecondaryAction: ui.secondary ? () => onRunAlertAction(ui.secondary!, first.id) : undefined,
      onDismiss: ui.showDismissX ? () => onDismissAlert(first.id) : undefined,
    };
  }
  if (pending?.external === true && !alertDismissed) {
    return {
      tint: C.care,
      title: pending.hired ? '被好友雇去打工了' : '宠物外出中',
      body: `${pending.kindCn}「${pending.name || pending.storyId.slice(0, 12)}」进行中，结束后自动接手。`,
      actionLabel: pending.hired && pet.online ? '立即召回' : '知道了',
      onAction: pending.hired && pet.online ? onRecall : onDismissExternalAlert,
      onDismiss: pending.hired && pet.online ? onDismissExternalAlert : undefined,
    };
  }
  if (pet.lastError && dismissedError !== pet.lastError) {
    return {
      tint: C.danger,
      title: '运行提示',
      body: friendlyError(pet.lastError),
      actionLabel: '关闭',
      onAction: () => onDismissLastError(pet.lastError),
    };
  }
  return null;
}
