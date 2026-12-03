import { BookOpen, Briefcase, Compass } from 'lucide-react';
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
  );
}
