import { useQuery } from '@tanstack/react-query';
import { X } from 'lucide-react';
import { api, PetOverviewDto } from '../../api';
import { C, clock, durationSeconds, friendlyError, kindLabel } from './petUtils';
import { PetSheet, ReportCard } from './PetPrimitives';

export function DiagnosticsSheet({
  pet,
  onClose,
  onUnblock,
  onDismissAlert,
  notifyGranted,
  onEnableNotify,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  onUnblock: (target?: string) => void;
  onDismissAlert: (id: string) => void;
  notifyGranted: boolean;
  onEnableNotify: () => void;
}) {
  const runsQuery = useQuery({
    queryKey: ['pet-runs', pet.uin],
    queryFn: () => api.runs(pet.uin, 60),
    staleTime: 5000,
  });
  const petRuns = (runsQuery.data ?? []).filter((r) => r.taskKey.startsWith('pet'));
  const history = (pet.rewardHistory ?? []).slice(-120);
  const keyOrder = Array.from(new Set(history.map((p) => p.key)))
    .map((key) => {
      const points = history.filter((p) => p.key === key);
      return { key, points: points.slice(-24), last: points[points.length - 1]?.atMs ?? 0 };
    })
    .sort((a, b) => b.last - a.last)
    .slice(0, 6);
  const curveMax = Math.max(1, ...history.map((p) => p.goldAvg));
  const curveMin = Math.min(...history.map((p) => p.goldAvg), curveMax);
  const palette = [C.accent, C.care, C.work, C.warning, C.danger, C.adventure];
  const series = keyOrder.map((group, gi) => ({
    ...group,
    color: palette[gi % palette.length],
    lastGold: group.points[group.points.length - 1]?.goldAvg ?? 0,
    points: group.points
      .map((p, i) => {
        const x = group.points.length <= 1 ? 0 : (i / (group.points.length - 1)) * 300;
        const y = 70 - ((p.goldAvg - curveMin) / Math.max(1, curveMax - curveMin)) * 60;
        return `${x.toFixed(1)},${y.toFixed(1)}`;
      })
      .join(' '),
  }));

  return (
    <PetSheet
      title="诊断"
      subtitle="今日/昨日日报 · 调度 · 流水"
      onClose={onClose}
      headerActions={
        !notifyGranted ? (
          <button
            type="button"
            onClick={onEnableNotify}
            className="cursor-pointer rounded-full px-2.5 py-1.5 text-[12px] font-medium"
            style={{ background: C.sunken, color: C.accent }}
          >
            开启通知
          </button>
        ) : undefined
      }
    >
      <div className="aev-tnum aev-scroll flex-1 overflow-y-auto px-5 pb-10">
        {(pet.alerts ?? []).length > 0 && (
          <section className="pt-4">
            <div className="aev-section-label px-1 pb-2">提醒</div>
            <div className="space-y-2">
              {pet.alerts.map((a) => (
                <div
                  key={a.id}
                  className="flex items-start gap-2 rounded-2xl px-3 py-2.5"
                  style={{ background: C.surface, border: `1px solid ${C.line}` }}
                >
                  <span
                    className="mt-1 h-2 w-2 shrink-0 rounded-full"
                    style={{ background: a.level === 'action' ? C.danger : C.accent }}
                  />
                  <div className="min-w-0 flex-1">
                    <div className="text-[13px]">{a.text}</div>
                    <div className="text-[12px]" style={{ color: C.faint }}>
                      {clock(a.atMs)}
                    </div>
                  </div>
                  <button
                    type="button"
                    className="rounded-full p-1"
                    style={{ background: C.sunken, color: C.muted }}
                    onClick={() => onDismissAlert(a.id)}
                    aria-label="划掉提醒"
                  >
                    <X className="h-3.5 w-3.5" />
                  </button>
                </div>
              ))}
            </div>
          </section>
        )}

        <section className="pt-4">
          <div className="aev-section-label px-1 pb-2">运行快照</div>
          <div className="grid grid-cols-2 gap-2">
            <div className="rounded-[12px] border border-[var(--line-subtle)] bg-[var(--bg-surface)] px-3 py-2.5">
              <div className="text-[12px] text-[var(--label-secondary)]">冒险池深 / 活池均价</div>
              <div className="tabular-nums mt-0.5 text-[14px] font-semibold text-[var(--label-primary)]">
                {pet.advCapObserved > 0 ? Math.round(pet.advCapObserved) : '先验'} / {pet.advEvLive > 0 ? pet.advEvLive.toFixed(1) : '—'}
              </div>
            </div>
            <div className="rounded-[12px] border border-[var(--line-subtle)] bg-[var(--bg-surface)] px-3 py-2.5">
              <div className="text-[12px] text-[var(--label-secondary)]">好友池 / 运行窗口</div>
              <div className="tabular-nums mt-0.5 text-[14px] font-semibold text-[var(--label-primary)]">
                {pet.friendRosterCount} 人 · {pet.windowStage || '常驻'}
              </div>
            </div>
          </div>
        </section>

        {pet.report ? (
          <div className="pt-4">
            <ReportCard title="今日" report={pet.report} />
          </div>
        ) : (
          <div className="pt-4 text-[13px]" style={{ color: C.muted }}>
            今日日报尚未生成
          </div>
        )}
        {pet.yesterday && (
          <div className="pt-3">
            <ReportCard title="昨日" report={pet.yesterday} />
          </div>
        )}

        {(pet.reports ?? []).length > 0 && (
          <section className="pt-5">
            <div className="aev-section-label px-1 pb-2">最近 7 天</div>
            <div className="rounded-[22px] px-4 py-3" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
              {(pet.reports ?? []).slice(-7).map((r) => {
                const max = Math.max(1, ...(pet.reports ?? []).slice(-7).map((x) => Math.abs(x.goldDelta)));
                const width = Math.max(4, Math.round((Math.abs(r.goldDelta) / max) * 100));
                return (
                  <div key={r.day} className="flex items-center gap-2 py-1.5 text-[12px]">
                    <span className="aev-tnum w-[70px]" style={{ color: C.muted }}>
                      {r.day.slice(5)}
                    </span>
                    <span className="aev-tnum w-10" style={{ color: C.muted }}>
                      {r.study + r.work + r.adventure} 次
                    </span>
                    <div className="h-2 flex-1 overflow-hidden rounded-full" style={{ background: C.sunken }}>
                      <div
                        className="h-full rounded-full"
                        style={{ width: `${width}%`, background: r.goldDelta >= 0 ? C.success : C.danger }}
                      />
                    </div>
                    <span className="aev-tnum w-12 text-right" style={{ color: r.goldDelta >= 0 ? C.success : C.danger }}>
                      {r.goldDelta >= 0 ? '+' : ''}
                      {r.goldDelta}
                    </span>
                  </div>
                );
              })}
            </div>
          </section>
        )}

        <section className="pt-5">
          <div className="aev-section-label px-1 pb-2">调度</div>
          <div className="rounded-[22px] px-4 py-3 text-[13px]" style={{ background: C.surface, border: `1px solid ${C.line}`, color: C.muted }}>
            <div>
              调度器：{pet.scheduler.running ? '运行中' : '已停'} · 并行 {pet.scheduler.accountsInFlight}
            </div>
            <div>
              长连接：{pet.online ? '在线' : '离线'} · {pet.dailyWindow || pet.windowStage || '无窗口'}
            </div>
            <div>
              下一轮：{pet.nextWakeAtMs > 0 ? clock(pet.nextWakeAtMs) : '—'} · 最近：{pet.scheduler.lastCycleDetail || 'idle'}
            </div>
            <div>最近动作：{pet.lastAction || '—'}</div>
            <div>最近结算：{pet.lastOutcome || '—'}</div>
            <div style={{ color: pet.lastError ? C.danger : C.muted }}>
              最近错误：{pet.lastError ? friendlyError(pet.lastError) : '—'}
            </div>
          </div>
        </section>

        <section className="pt-5">
          <div className="aev-section-label px-1 pb-2">计数</div>
          <div className="flex flex-wrap gap-1.5">
            {Object.entries(pet.counters).map(([k, v]) => (
              <span key={k} className="aev-pill" style={{ background: C.sunken, color: C.ink }}>
                {k} <span className="aev-tnum">{v}</span>
              </span>
            ))}
            {Object.keys(pet.counters).length === 0 && (
              <span className="text-[13px]" style={{ color: C.muted }}>
                今天还没有计数
              </span>
            )}
          </div>
        </section>

        <section className="pt-5">
          <div className="aev-section-label px-1 pb-2">PK</div>
          <div className="rounded-[22px] px-4 py-3" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            <div className="flex items-end justify-between">
              <div>
                <div className="text-[12px]" style={{ color: C.muted }}>
                  今日胜率
                </div>
                <div className="aev-tnum text-[24px] font-semibold">{pet.report.pkWinRate ?? 0}%</div>
              </div>
              <div className="text-right text-[12px]" style={{ color: C.muted }}>
                {pet.report.pkWin ?? 0} 胜 / {pet.report.pkLoss ?? 0} 负
              </div>
            </div>
            {(pet.pkHistory ?? []).slice(-8).reverse().map((r) => (
              <div key={`${r.uin}-${r.atMs}`} className="mt-2 flex items-center gap-2 border-t pt-2 text-[12px]" style={{ borderColor: C.line }}>
                <span
                  className="aev-pill"
                  style={{
                    background: r.won ? `color-mix(in srgb, ${C.success} 14%, transparent)` : `color-mix(in srgb, ${C.danger} 14%, transparent)`,
                    color: r.won ? C.success : C.danger,
                  }}
                >
                  {r.won == null ? '?' : r.won ? '胜' : '负'}
                </span>
                <span className="min-w-0 flex-1 truncate">{r.name || r.uin}</span>
                <span className="aev-tnum" style={{ color: C.muted }}>
                  {r.power}
                </span>
                <span className="aev-tnum" style={{ color: C.faint }}>
                  {clock(r.atMs)}
                </span>
              </div>
            ))}
            {(pet.pkHistory ?? []).length === 0 && (
              <div className="mt-2 text-[12px]" style={{ color: C.muted }}>
                还没有 PK 记录
              </div>
            )}
            {(pet.pkExcludedUins ?? []).length > 0 && (
              <div className="mt-3 border-t pt-2" style={{ borderColor: C.line }}>
                <div className="text-[12px]" style={{ color: C.muted }}>
                  已拉黑 {pet.pkExcludedUins.length} 人
                </div>
                <div className="mt-1 flex flex-wrap gap-1.5">
                  {pet.pkExcludedUins.map((u) => (
                    <button key={u} type="button" className="aev-pill" style={{ background: C.sunken, color: C.ink }} onClick={() => onUnblock(u)}>
                      {u} · 解除
                    </button>
                  ))}
                </div>
                <button type="button" className="mt-2 text-[12px]" style={{ color: C.accent }} onClick={() => onUnblock()}>
                  清空名单
                </button>
              </div>
            )}
          </div>
        </section>

        {Object.keys(pet.learned ?? {}).length > 0 && (
          <section className="pt-5">
            <div className="aev-section-label px-1 pb-2">收益学习</div>
            <div className="rounded-[22px] px-4 py-2 text-[12px]" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
              {Object.entries(pet.learned ?? {})
                .sort((a, b) => b[1].count - a[1].count)
                .slice(0, 8)
                .map(([k, s]) => (
                  <div key={k} className="flex items-center gap-2 border-b py-1.5 last:border-b-0" style={{ borderColor: C.line }}>
                    <span className="aev-tnum w-12">{k}</span>
                    <span style={{ color: C.muted }}>×{s.count}</span>
                    <span className="ml-auto" style={{ color: C.muted }}>
                      金 {s.count > 0 ? Math.round(s.gold / s.count) : 0} · 分 {s.count > 0 ? Math.round(s.points / s.count) : 0}
                    </span>
                  </div>
                ))}
            </div>
          </section>
        )}

        {history.length > 0 && (
          <section className="pt-5">
            <div className="aev-section-label px-1 pb-2">收益曲线</div>
            <div className="rounded-[22px] px-4 py-3" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
              <svg viewBox="0 0 300 80" className="h-[92px] w-full" preserveAspectRatio="none">
                {series.map((s) => (
                  <polyline
                    key={s.key}
                    points={s.points}
                    fill="none"
                    stroke={s.color}
                    strokeWidth="2"
                    vectorEffect="non-scaling-stroke"
                  />
                ))}
              </svg>
              <div className="mt-1 flex flex-wrap gap-1.5 text-[12px]" style={{ color: C.muted }}>
                {series.map((s) => (
                  <span key={s.key} className="inline-flex items-center gap-1">
                    <span className="h-1.5 w-3 rounded-full" style={{ background: s.color }} />
                    {s.key.startsWith('adv:') ? `冒险·${s.key.slice(4)}` : s.key} 金{s.lastGold}
                  </span>
                ))}
              </div>
              <div className="mt-1 text-[12px]" style={{ color: C.faint }}>
                最近 {history.length} 个学习点 · 按 key 分线
              </div>
            </div>
          </section>
        )}

        <section className="pt-5">
          <div className="aev-section-label px-1 pb-2">时间线</div>
          <div className="rounded-[22px] py-1" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            {[...pet.timeline]
              .reverse()
              .slice(0, 20)
              .map((e, i) => (
                <div key={`${e.atMs}-${i}`} className="flex items-center gap-2 border-b px-3 py-2 last:border-b-0" style={{ borderColor: C.line }}>
                  <span className="aev-tnum w-10 text-[12px]" style={{ color: C.muted }}>
                    {clock(e.atMs)}
                  </span>
                  <span className="text-[13px] font-medium">{kindLabel(e.kind)}</span>
                  <span className="min-w-0 flex-1 truncate text-[12px]" style={{ color: C.muted }}>
                    {e.name || e.note || '—'}
                  </span>
                  <span className="aev-tnum text-[12px]" style={{ color: C.faint }}>
                    {e.seconds > 0 ? durationSeconds(e.seconds) : ''}
                  </span>
                </div>
              ))}
            {pet.timeline.length === 0 && (
              <div className="px-3 py-4">
                <div className="text-[13px] font-semibold">今天还没开工</div>
                <div className="mt-1 text-[12px]" style={{ color: C.muted }}>
                  开工后每一件事都会记在这里。
                </div>
              </div>
            )}
          </div>
        </section>

        <section className="pt-5">
          <div className="aev-section-label px-1 pb-2">宠物流水</div>
          <div className="rounded-[22px] py-1" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            {petRuns.slice(0, 20).map((r) => (
              <div key={r.id} className="border-b px-3 py-2 last:border-b-0" style={{ borderColor: C.line }}>
                <div className="flex items-center gap-2">
                  <span className="text-[12px] font-medium">{r.taskKey}</span>
                  <span
                    className="aev-pill"
                    style={{
                      background: r.ok ? `color-mix(in srgb, ${C.success} 14%, transparent)` : `color-mix(in srgb, ${C.danger} 14%, transparent)`,
                      color: r.ok ? C.success : C.danger,
                    }}
                  >
                    {r.ok ? 'OK' : r.pending ? 'PENDING' : 'FAILED'}
                  </span>
                  <span className="aev-tnum ml-auto text-[12px]" style={{ color: C.faint }}>
                    {clock(r.createdAt)}
                  </span>
                </div>
                <div className="mt-0.5 truncate text-[12px]" style={{ color: C.muted }}>
                  {r.detail}
                </div>
              </div>
            ))}
            {petRuns.length === 0 && (
              <div className="px-3 py-4 text-[13px]" style={{ color: C.muted }}>
                暂无宠物流水
              </div>
            )}
          </div>
        </section>
      </div>
    </PetSheet>
  );
}
