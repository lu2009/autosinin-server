import { useId, useState } from 'react';
import { BookOpen, Briefcase, Compass } from 'lucide-react';

/** Fritsch-Carlson 单调三次贝塞尔路径：平滑且不会产生过冲或搓衣板波浪。 */
function buildSmoothPath(pts: { x: number; y: number }[]): string {
  const n = pts.length;
  if (n === 0) return '';
  if (n === 1) return `M ${pts[0].x.toFixed(2)} ${pts[0].y.toFixed(2)}`;
  if (n === 2) {
    return `M ${pts[0].x.toFixed(2)} ${pts[0].y.toFixed(2)} L ${pts[1].x.toFixed(2)} ${pts[1].y.toFixed(2)}`;
  }

  const dx: number[] = [];
  const dy: number[] = [];
  const m: number[] = [];
  for (let i = 0; i < n - 1; i++) {
    const dxi = Math.max(1e-4, pts[i + 1].x - pts[i].x);
    const dyi = pts[i + 1].y - pts[i].y;
    dx.push(dxi);
    dy.push(dyi);
    m.push(dyi / dxi);
  }

  const t: number[] = new Array(n).fill(0);
  t[0] = m[0];
  t[n - 1] = m[n - 2];
  for (let i = 1; i < n - 1; i++) {
    if (m[i - 1] * m[i] <= 0) {
      t[i] = 0;
    } else {
      const w1 = 2 * dx[i] + dx[i - 1];
      const w2 = dx[i] + 2 * dx[i - 1];
      t[i] = (w1 + w2) / (w1 / m[i - 1] + w2 / m[i]);
    }
  }

  let d = `M ${pts[0].x.toFixed(2)} ${pts[0].y.toFixed(2)}`;
  for (let i = 0; i < n - 1; i++) {
    const p0 = pts[i];
    const p1 = pts[i + 1];
    const h = dx[i] / 3;
    const c1x = p0.x + h;
    const c1y = p0.y + t[i] * h;
    const c2x = p1.x - h;
    const c2y = p1.y - t[i + 1] * h;
    d += ` C ${c1x.toFixed(2)} ${c1y.toFixed(2)}, ${c2x.toFixed(2)} ${c2y.toFixed(2)}, ${p1.x.toFixed(2)} ${p1.y.toFixed(2)}`;
  }
  return d;
}
import { PetOverviewDto } from '../../api';
import { Badge } from '../ui/Badge';
import {
  C,
  STATUS_REWARD_NAMES,
  attrTotal,
  clock,
  durationMinutes,
  normalizeRewards,
  rewardTotal,
} from './petUtils';

export function PetPerformanceCard({
  pet,
  now,
  mode,
  goalKey,
  attr,
}: {
  pet: PetOverviewDto;
  now: number;
  mode: 'auto' | 'only' | 'custom';
  goalKey: 'gold' | 'points' | 'attr';
  attr: string;
}) {
  const gradId = useId();
  const [hoverIdx, setHoverIdx] = useState<number | null>(null);
  const studyWorkMin = (pet.minutes?.study ?? 0) + (pet.minutes?.work ?? 0);
  const adventureMin = pet.minutes?.adventure ?? 0;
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

  return (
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
          const gMin = Math.min(...golds);
          const gMax = Math.max(...golds);
          const span = gMax - gMin;
          const w = 300;
          const h = 56;
          const padY = 7;
          const pts = goldCurve.map((p) => ({
            x: ((p.atMs - t0) / (t1 - t0)) * w,
            y: span === 0 ? h / 2 : padY + (h - 2 * padY) * (1 - (p.gold - gMin) / span),
            raw: p,
          }));
          const linePath = buildSmoothPath(pts);
          const areaPath = `${linePath} L ${pts[pts.length - 1].x.toFixed(2)} ${h} L ${pts[0].x.toFixed(2)} ${h} Z`;
          const baseY =
            pet.goldStart >= gMin && pet.goldStart <= gMax && span > 0
              ? padY + (h - 2 * padY) * (1 - (pet.goldStart - gMin) / span)
              : null;
          const activeIdx = hoverIdx !== null && hoverIdx < pts.length ? hoverIdx : pts.length - 1;
          const activePt = pts[activeIdx];
          const isHovering = hoverIdx !== null && hoverIdx < pts.length;
          const hoverDelta = pet.goldStart >= 0 ? Math.round(activePt.raw.gold - pet.goldStart) : null;

          return (
            <div className="mt-3 rounded-[12px] bg-[var(--bg-sunken)] px-3 pt-2.5 pb-2">
              <div className="mb-1.5 flex items-baseline justify-between gap-2 text-[12px] tabular-nums">
                {isHovering ? (
                  <span className="font-medium text-[var(--label-primary)]">
                    {clock(activePt.raw.atMs)} · {Math.round(activePt.raw.gold)} 金币
                    {hoverDelta !== null && (
                      <span className="ml-1.5" style={{ color: hoverDelta >= 0 ? 'var(--tint-green-text)' : 'var(--tint-red-text)' }}>
                        ({hoverDelta >= 0 ? '+' : '−'}{Math.abs(hoverDelta)})
                      </span>
                    )}
                  </span>
                ) : (
                  <span className="text-[var(--label-tertiary)]">
                    {span === 0 ? `平稳 ${Math.round(gMin)}` : `低 ${Math.round(gMin)} · 高 ${Math.round(gMax)}`}
                  </span>
                )}
                <span className="text-[var(--label-tertiary)]">
                  {Math.round(goldCurve[0].gold)} → {Math.round(goldCurve[goldCurve.length - 1].gold)}
                </span>
              </div>

              <div
                className="relative h-14 w-full select-none"
                onMouseMove={(e) => {
                  const rect = e.currentTarget.getBoundingClientRect();
                  if (rect.width <= 0) return;
                  const ratio = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width));
                  const targetX = ratio * w;
                  let best = 0;
                  let bestDist = Infinity;
                  for (let i = 0; i < pts.length; i++) {
                    const dist = Math.abs(pts[i].x - targetX);
                    if (dist < bestDist) {
                      bestDist = dist;
                      best = i;
                    }
                  }
                  setHoverIdx(best);
                }}
                onMouseLeave={() => setHoverIdx(null)}
              >
                <svg
                  viewBox={`0 0 ${w} ${h}`}
                  preserveAspectRatio="none"
                  className="h-full w-full overflow-visible"
                  aria-label={`今日金币曲线，从 ${goldCurve[0].gold} 到 ${goldCurve[goldCurve.length - 1].gold}`}
                >
                  <defs>
                    <linearGradient id={gradId} x1="0" y1="0" x2="0" y2="1">
                      <stop offset="0%" stopColor={heroTint} stopOpacity="0.22" />
                      <stop offset="100%" stopColor={heroTint} stopOpacity="0" />
                    </linearGradient>
                  </defs>
                  {baseY !== null && (
                    <line
                      x1="0"
                      x2={w}
                      y1={baseY.toFixed(2)}
                      y2={baseY.toFixed(2)}
                      stroke="var(--line-subtle)"
                      strokeWidth="1"
                      strokeDasharray="3 3"
                      vectorEffect="non-scaling-stroke"
                    />
                  )}
                  <path d={areaPath} fill={`url(#${gradId})`} />
                  <path
                    d={linePath}
                    fill="none"
                    stroke={heroTint}
                    strokeWidth="1.75"
                    strokeLinecap="round"
                    strokeLinejoin="round"
                    vectorEffect="non-scaling-stroke"
                  />
                </svg>

                {isHovering && (
                  <div
                    className="pointer-events-none absolute top-0 bottom-0 w-px"
                    style={{
                      left: `${(activePt.x / w) * 100}%`,
                      backgroundColor: 'var(--line-subtle)',
                    }}
                  />
                )}
                <div
                  className="pointer-events-none absolute h-2 w-2 -translate-x-1/2 -translate-y-1/2 rounded-full ring-2 ring-[var(--bg-sunken)]"
                  style={{
                    left: `${(activePt.x / w) * 100}%`,
                    top: `${(activePt.y / h) * 100}%`,
                    backgroundColor: heroTint,
                  }}
                />
              </div>

              <div className="mt-1 flex justify-between text-[12px] tabular-nums text-[var(--label-tertiary)]">
                <span>{clock(t0)}</span>
                <span>{clock(t1)}</span>
              </div>
            </div>
          );
        })()}
        {rewardChips.length > 0 && (
          <div className="mt-3">
            <div className="mb-1.5 text-[12px] font-medium text-[var(--label-secondary)]">
              服务器实发
            </div>
            <div className="flex flex-wrap gap-1.5">
              {rewardChips.slice(0, 8).map(([k, v]) => (
                <span
                  key={k}
                  className="tabular-nums rounded-full bg-[var(--bg-sunken)] px-2.5 py-0.5 text-[12px] font-medium text-[var(--label-primary)]"
                >
                  {k} {v >= 0 ? `+${v}` : v}
                </span>
              ))}
            </div>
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
              <div className="tabular-nums flex flex-wrap gap-x-2.5 gap-y-0.5 text-[12px] text-[var(--label-tertiary)]">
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
  );
}
