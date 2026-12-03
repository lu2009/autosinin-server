import { createContext, useCallback, useContext, useEffect, useMemo, useRef, type ReactNode } from 'react';
import { X } from 'lucide-react';
import { PetDayReportDto, PetTimelineEventDto } from '../../api';
import { C, Mood, clock, durationMinutes, durationSeconds, kindIcon, kindLabel, kindTint, normalizeRewards, rewardTotal } from './petUtils';

export const PetDrawerNavContext = createContext<ReactNode>(null);

interface PetDrawerHost {
  nav: ReactNode;
  registerClose: (fn: () => void) => () => void;
}

const PetDrawerHostContext = createContext<PetDrawerHost | null>(null);

export function PetDrawerShell({ onClose, nav, children }: { onClose: () => void; nav?: ReactNode; children: ReactNode }) {
  const closeHandlerRef = useRef<(() => void) | null>(null);
  const triggerClose = useCallback(() => { (closeHandlerRef.current ?? onClose)(); }, [onClose]);
  const registerClose = useCallback((fn: () => void) => {
    closeHandlerRef.current = fn;
    return () => { if (closeHandlerRef.current === fn) closeHandlerRef.current = null; };
  }, []);
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') triggerClose(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [triggerClose]);
  const hostValue = useMemo<PetDrawerHost>(() => ({ nav, registerClose }), [nav, registerClose]);
  return (
    <div className="animate-backdrop-in fixed inset-0 z-50 flex justify-end bg-black/30" onClick={triggerClose} role="dialog" aria-modal="true">
      <div className="animate-drawer-in flex h-full w-full max-w-[480px] flex-col border-l border-[var(--line-subtle)] bg-[var(--bg-elevated)]" style={{ boxShadow: 'var(--shadow-sheet)' }} onClick={(e) => e.stopPropagation()}>
        <PetDrawerHostContext.Provider value={hostValue}>{children}</PetDrawerHostContext.Provider>
      </div>
    </div>
  );
}

export function PetSheet({
  title,
  subtitle,
  variant = 'drawer',
  zIndexClass = 'z-50',
  onClose,
  headerActions,
  children,
}: {
  title: string;
  subtitle?: string;
  variant?: 'drawer' | 'modal';
  zIndexClass?: string;
  onClose: () => void;
  headerActions?: React.ReactNode;
  children: React.ReactNode;
}) {
  const legacyNav = useContext(PetDrawerNavContext);
  const host = useContext(PetDrawerHostContext);
  const isHosted = host !== null && variant === 'drawer' && zIndexClass === 'z-50';
  const drawerNav = isHosted ? host.nav : legacyNav;
  useEffect(() => {
    if (isHosted) return host.registerClose(onClose);
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [host, isHosted, onClose]);

  if (variant === 'modal') {
    return (
      <div
        className={`animate-backdrop-in fixed inset-0 ${zIndexClass} flex items-center justify-center bg-black/35 p-4`}
        onClick={onClose}
        role="dialog"
        aria-modal="true"
      >
        <div
          className="aev-sheet flex max-h-[88vh] w-full max-w-[440px] flex-col overflow-hidden rounded-[20px] border border-[var(--line-subtle)] bg-[var(--bg-elevated)]"
          style={{ boxShadow: 'var(--shadow-sheet)' }}
          onClick={(e) => e.stopPropagation()}
        >
          <div className="flex items-center justify-between gap-3 border-b border-[var(--line-subtle)] px-5 py-4">
            <div className="min-w-0">
              <div className="truncate text-[16px] font-semibold text-[var(--label-primary)]">
                {title}
              </div>
              {subtitle && (
                <div className="mt-0.5 truncate text-[12px] text-[var(--label-secondary)]">
                  {subtitle}
                </div>
              )}
            </div>
            <div className="flex shrink-0 items-center gap-2">
              {headerActions}
              <button
                type="button"
                onClick={onClose}
                className="grid h-8 w-8 place-items-center rounded-full bg-[var(--bg-sunken)] text-[var(--label-secondary)] transition-colors hover:text-[var(--label-primary)]"
                aria-label="关闭"
              >
                <X className="h-4 w-4" />
              </button>
            </div>
          </div>
          {children}
        </div>
      </div>
    );
  }

  const drawerBody = (
    <>
      <div className="flex items-center justify-between gap-3 border-b border-[var(--line-subtle)] px-5 py-4">
        <div className="min-w-0"><div className="truncate text-[17px] font-semibold tracking-tight text-[var(--label-primary)]">{title}</div>{subtitle && <div className="mt-0.5 truncate text-[12px] text-[var(--label-secondary)]">{subtitle}</div>}</div>
        <div className="flex shrink-0 items-center gap-2">{headerActions}<button type="button" onClick={onClose} className="grid h-8 w-8 place-items-center rounded-full bg-[var(--bg-sunken)] text-[var(--label-secondary)] transition-colors hover:text-[var(--label-primary)]" aria-label="关闭"><X className="h-4 w-4" /></button></div>
      </div>
      {drawerNav && <div className="border-b border-[var(--line-subtle)] px-5 py-2.5">{drawerNav}</div>}
      {children}
    </>
  );
  if (isHosted) return drawerBody;
  return (
    <div
      className={`animate-backdrop-in fixed inset-0 ${zIndexClass} flex justify-end bg-black/30`}
      onClick={onClose}
      role="dialog"
      aria-modal="true"
    >
      <div
        className="animate-drawer-in flex h-full w-full max-w-[480px] flex-col border-l border-[var(--line-subtle)] bg-[var(--bg-elevated)]"
        style={{
          boxShadow: 'var(--shadow-sheet)',
        }}
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between gap-3 border-b border-[var(--line-subtle)] px-5 py-4">
          <div className="min-w-0">
            <div className="truncate text-[17px] font-semibold tracking-tight text-[var(--label-primary)]">
              {title}
            </div>
            {subtitle && (
              <div className="mt-0.5 truncate text-[12px] text-[var(--label-secondary)]">
                {subtitle}
              </div>
            )}
          </div>
          <div className="flex shrink-0 items-center gap-2">
            {headerActions}
            <button
              type="button"
              onClick={onClose}
              className="grid h-8 w-8 place-items-center rounded-full bg-[var(--bg-sunken)] text-[var(--label-secondary)] transition-colors hover:text-[var(--label-primary)]"
              aria-label="关闭"
            >
              <X className="h-4 w-4" />
            </button>
          </div>
        </div>
        {drawerNav && (
          <div className="border-b border-[var(--line-subtle)] px-5 py-2.5">
            {drawerNav}
          </div>
        )}
        {drawerBody}
      </div>
    </div>
  );
}

export function PetGlyph({ mood, tint, size = 132 }: { mood: Mood; tint: string; size?: number }) {
  const face = 'var(--label-primary)';
  return (
    <svg viewBox="0 0 132 132" className="relative" style={{ width: size, height: size }} aria-hidden>
      <g className="aev-pet-breath">
        <ellipse cx="66" cy="112" rx="38" ry="5" fill="#000" opacity="0.08" />
        <path
          d="M66 24 C94 24 112 44 112 72 C112 98 94 112 66 112 C38 112 20 98 20 72 C20 44 38 24 66 24 Z"
          fill="var(--aev-pet-body)"
        />
        <path d="M66 26 L66 12" stroke={tint} strokeWidth="3.5" strokeLinecap="round" />
        <path d="M66 14 C58 4 44 4 42 10 C46 18 58 20 66 14 Z" fill={tint} />
        <path d="M66 12 C72 2 86 1 90 7 C86 15 74 18 66 12 Z" fill={tint} />
        {mood === 'SLEEP' ? (
          <g stroke={face} strokeWidth="3" strokeLinecap="round" fill="none">
            <path d="M46 68 q6 6 12 0" />
            <path d="M74 68 q6 6 12 0" />
          </g>
        ) : (
          <g className="aev-pet-blink">
            <ellipse cx={mood === 'BUSY' ? 54 : 52} cy={mood === 'BUSY' ? 66 : 68} rx="4" ry="5" fill={face} />
            <ellipse cx={mood === 'BUSY' ? 82 : 80} cy={mood === 'BUSY' ? 66 : 68} rx="4" ry="5" fill={face} />
          </g>
        )}
        {mood === 'WORRIED' && (
          <g stroke={face} strokeWidth="2.5" strokeLinecap="round">
            <path d="M45 62 L59 57" />
            <path d="M87 62 L73 57" />
          </g>
        )}
        {mood === 'SLEEP' ? (
          <text x="104" y="34" fill={C.faint} fontSize="13" fontWeight="600">
            z
          </text>
        ) : (
          <path
            d={mood === 'WORRIED' ? 'M60 86 q6 -4 12 0' : 'M60 84 q6 5 12 0'}
            stroke={face}
            strokeWidth="2.4"
            strokeLinecap="round"
            fill="none"
          />
        )}
        <ellipse cx="42" cy="82" rx="6" ry="3" fill="#FF8FA3" opacity="0.5" />
        <ellipse cx="90" cy="82" rx="6" ry="3" fill="#FF8FA3" opacity="0.5" />
      </g>
    </svg>
  );
}

export function Ring({ progress, tint, size = 220 }: { progress: number | null; tint: string; size?: number }) {
  const r = 104;
  const c = 2 * Math.PI * r;
  return (
    <svg viewBox="0 0 220 220" className="absolute -rotate-90" style={{ width: size, height: size }} aria-hidden>
      <circle cx="110" cy="110" r={r} fill="none" stroke={C.sunken} strokeWidth="12" opacity="0.9" />
      {progress != null && (
        <circle
          cx="110"
          cy="110"
          r={r}
          fill="none"
          stroke={tint}
          strokeWidth="12"
          strokeLinecap="round"
          strokeDasharray={c}
          strokeDashoffset={c * (1 - progress)}
          style={{ transition: 'stroke-dashoffset 1s linear, stroke 0.3s ease' }}
        />
      )}
    </svg>
  );
}

export function SectionLabel({ children, trailing }: { children: React.ReactNode; trailing?: React.ReactNode }) {
  return (
    <div className="flex items-end justify-between px-1 pb-2 pt-5">
      <span className="aev-section-label" style={{ padding: 0 }}>
        {children}
      </span>
      {trailing}
    </div>
  );
}

export function AlertStrip({
  tint,
  title,
  body,
  actionLabel,
  onAction,
  secondaryActionLabel,
  onSecondaryAction,
  onDismiss,
}: {
  tint: string;
  title: string;
  body: string;
  actionLabel?: string;
  onAction?: () => void;
  secondaryActionLabel?: string;
  onSecondaryAction?: () => void;
  onDismiss?: () => void;
}) {
  return (
    <div
      className="mt-4 flex items-start gap-3 rounded-[20px] px-4 py-3.5"
      style={{
        background: `color-mix(in srgb, ${tint} 10%, transparent)`,
        border: `1px solid color-mix(in srgb, ${tint} 25%, transparent)`,
      }}
    >
      <span
        className="mt-0.5 h-[22px] w-[22px] shrink-0 rounded-full"
        style={{ background: `color-mix(in srgb, ${tint} 18%, transparent)` }}
      >
        <span className="block h-full w-full rounded-full" style={{ boxShadow: `inset 0 0 0 2px ${tint}` }} />
      </span>
      <div className="min-w-0 flex-1">
        <div className="text-[14px] font-semibold" style={{ color: C.ink }}>
          {title}
        </div>
        <div className="mt-0.5 text-[12.5px]" style={{ color: C.muted }}>
          {body}
        </div>
        {((actionLabel && onAction) || (secondaryActionLabel && onSecondaryAction)) && (
          <div className="mt-1.5 flex flex-wrap items-center gap-3">
            {actionLabel && onAction && (
              <button type="button" onClick={onAction} className="cursor-pointer text-[12.5px] font-semibold" style={{ color: tint }}>
                {actionLabel} ›
              </button>
            )}
            {secondaryActionLabel && onSecondaryAction && (
              <button type="button" onClick={onSecondaryAction} className="cursor-pointer text-[12.5px] font-medium" style={{ color: C.muted }}>
                {secondaryActionLabel}
              </button>
            )}
          </div>
        )}
      </div>
      {onDismiss && (
        <button
          type="button"
          onClick={onDismiss}
          className="grid h-6 w-6 shrink-0 place-items-center rounded-full transition-colors hover:bg-black/5"
          style={{ color: C.muted }}
          aria-label="关闭提醒"
          title="不再提醒"
        >
          <X className="h-3.5 w-3.5" />
        </button>
      )}
    </div>
  );
}

export function Group({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <section className="pt-5">
      <div className="aev-section-label px-1 pb-2">{title}</div>
      <div className="rounded-[20px] px-4" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
        {children}
      </div>
    </section>
  );
}

export function TimelineRow({
  event,
  live,
  last,
  count = 1,
  totalSeconds,
  tailAtMs,
}: {
  event: PetTimelineEventDto;
  live: boolean;
  last: boolean;
  count?: number;
  totalSeconds?: number;
  tailAtMs?: number;
}) {
  const tint = kindTint(event.kind);
  const Icon = kindIcon(event.kind);
  const merged = count > 1;
  const durSec = merged ? (totalSeconds ?? event.seconds) : event.seconds;
  const headClock = clock(event.atMs);
  const tailClock = merged && tailAtMs ? clock(tailAtMs) : headClock;
  const timeLabel = merged && tailClock !== headClock ? `${tailClock}–${headClock}` : headClock;
  return (
    <div className="flex gap-3 px-4 py-3">
      <div className="flex w-5 flex-col items-center">
        <span
          className="mt-0.5 grid h-5 w-5 shrink-0 place-items-center rounded-full"
          style={{
            background: `color-mix(in srgb, ${tint} 15%, transparent)`,
            color: tint,
            boxShadow: live ? `0 0 0 3px color-mix(in srgb, ${tint} 20%, transparent)` : undefined,
          }}
        >
          <Icon className="h-3 w-3" />
        </span>
        {!last && <span className="mt-1.5 w-[2px] flex-1" style={{ background: C.line }} />}
      </div>
      <div className="min-w-0 flex-1 pb-0.5">
        <div className="flex items-baseline justify-between gap-2">
          <div className="flex min-w-0 items-center gap-1.5">
            <span className="truncate text-[14px] font-semibold" style={{ color: C.ink }}>
              {event.name || kindLabel(event.kind)}
            </span>
            {merged && (
              <span
                className="aev-tnum shrink-0 rounded-full px-1.5 py-0.5 text-[11px] font-semibold leading-none"
                style={{ background: `color-mix(in srgb, ${tint} 14%, transparent)`, color: tint }}
              >
                ×{count}
              </span>
            )}
          </div>
          <span className="aev-tnum shrink-0 text-[12px]" style={{ color: C.muted }}>
            {timeLabel}
          </span>
        </div>
        {(merged || event.note || durSec > 0) && (
          <div className="mt-0.5 flex items-center gap-2 text-[12px]" style={{ color: C.muted }}>
            {merged ? (
              <span className="truncate">
                连续 {count} 次{durSec > 0 ? ` · 合计 ${durationSeconds(durSec)}` : ''}
              </span>
            ) : (
              <>
                {event.note && <span className="truncate">{event.note}</span>}
                {durSec > 0 && <span className="aev-tnum shrink-0">{durationSeconds(durSec)}</span>}
              </>
            )}
          </div>
        )}
      </div>
    </div>
  );
}

export function ReportCard({ title, report }: { title: string; report: PetDayReportDto }) {
  const up = report.goldDelta >= 0;
  const busyMin = report.studyMinutes + report.workMinutes + report.adventureMinutes;
  const goldSign = up ? `赚了 ${report.goldDelta}` : `花了 ${-report.goldDelta}`;
  const headline = busyMin <= 0 ? `基本在休息，金币${goldSign}。` : `忙了 ${durationMinutes(busyMin)}，金币${goldSign}。`;
  const rewards = normalizeRewards(report.rewards ?? {});
  const extras: string[] = [];
  if (report.pk > 0) extras.push(`PK ${report.pk} 场赢 ${report.pkWin}`);
  if (report.hires > 0) extras.push(`雇佣 ${report.hires} 次`);
  if (report.friendCare > 0) extras.push(`帮好友 ${report.friendCare} 次`);
  if (report.coinBags > 0) extras.push(`福袋 ${report.coinBags} 个`);

  return (
    <div className="aev-card flex-1 p-4">
      <div className="flex items-baseline justify-between gap-2">
        <div className="text-[12px] font-semibold tracking-wider uppercase" style={{ color: C.muted }}>
          {title}
        </div>
        <div className="aev-tnum text-[12px]" style={{ color: C.muted }}>
          {report.day}
        </div>
      </div>
      <div className="mt-1.5 text-[13px] font-semibold" style={{ color: C.ink }}>
        {headline}
      </div>

      {/* 第一排：学习 / 打工 / 冒险 / 金币 */}
      <div className="mt-3 grid grid-cols-4 gap-2">
        <div className="rounded-[10px] px-2.5 py-2" style={{ background: C.sunken }}>
          <div className="text-[11px]" style={{ color: C.muted }}>学习</div>
          <div className="aev-tnum mt-0.5 text-[14px] font-semibold" style={{ color: C.study }}>
            {report.study}<span className="ml-0.5 text-[11px] font-normal" style={{ color: C.muted }}>次</span>
          </div>
        </div>
        <div className="rounded-[10px] px-2.5 py-2" style={{ background: C.sunken }}>
          <div className="text-[11px]" style={{ color: C.muted }}>打工</div>
          <div className="aev-tnum mt-0.5 text-[14px] font-semibold" style={{ color: C.work }}>
            {report.work}<span className="ml-0.5 text-[11px] font-normal" style={{ color: C.muted }}>次</span>
          </div>
        </div>
        <div className="rounded-[10px] px-2.5 py-2" style={{ background: C.sunken }}>
          <div className="text-[11px]" style={{ color: C.muted }}>冒险</div>
          <div className="aev-tnum mt-0.5 text-[14px] font-semibold" style={{ color: C.adventure }}>
            {report.adventure}<span className="ml-0.5 text-[11px] font-normal" style={{ color: C.muted }}>次</span>
          </div>
        </div>
        <div className="rounded-[10px] px-2.5 py-2" style={{ background: C.sunken }}>
          <div className="text-[11px]" style={{ color: C.muted }}>金币</div>
          <div className="aev-tnum mt-0.5 text-[14px] font-semibold" style={{ color: up ? C.success : C.danger }}>
            {up ? '+' : '−'}{Math.abs(report.goldDelta)}
          </div>
        </div>
      </div>

      {/* 第二排：实收涨幅（魅力 / 智力 / 力量 / 工分，固定口径，没有就是 +0） */}
      <div className="mt-2 grid grid-cols-4 gap-2">
        <div className="rounded-[10px] px-2.5 py-2" style={{ background: C.sunken }}>
          <div className="text-[11px]" style={{ color: C.muted }}>魅力</div>
          <div className="aev-tnum mt-0.5 text-[13px] font-semibold" style={{ color: C.care }}>
            +{rewardTotal(rewards, '魅力')}
          </div>
        </div>
        <div className="rounded-[10px] px-2.5 py-2" style={{ background: C.sunken }}>
          <div className="text-[11px]" style={{ color: C.muted }}>智力</div>
          <div className="aev-tnum mt-0.5 text-[13px] font-semibold" style={{ color: C.study }}>
            +{rewardTotal(rewards, '智力')}
          </div>
        </div>
        <div className="rounded-[10px] px-2.5 py-2" style={{ background: C.sunken }}>
          <div className="text-[11px]" style={{ color: C.muted }}>力量</div>
          <div className="aev-tnum mt-0.5 text-[13px] font-semibold" style={{ color: C.adventure }}>
            +{rewardTotal(rewards, '力量')}
          </div>
        </div>
        <div className="rounded-[10px] px-2.5 py-2" style={{ background: C.sunken }}>
          <div className="text-[11px]" style={{ color: C.muted }}>工分</div>
          <div className="aev-tnum mt-0.5 text-[13px] font-semibold" style={{ color: C.work }}>
            +{rewardTotal(rewards, '工分')}
          </div>
        </div>
      </div>

      {extras.length > 0 && (
        <div className="mt-2.5 text-[12px]" style={{ color: C.muted }}>
          {extras.join(' · ')}
        </div>
      )}
    </div>
  );
}
