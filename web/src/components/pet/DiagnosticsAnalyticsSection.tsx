import { useState } from 'react';
import { PetDayReportDto, PetOverviewDto, TaskRunDto } from '../../api';
import { C, attrTotal, clock, durationMinutes, normalizeRewards, rewardTotal } from './petUtils';

const COUNTER_LABELS: Record<string, string> = {
  study: '学习',
  work: '打工',
  adventure: '冒险',
  pk: 'PK',
  pk_win: 'PK 胜',
  pk_loss: 'PK 负',
  feed: '喂食',
  bath: '洗澡',
  hire: '雇佣',
  recall: '召回',
  spark: '火花踩踩',
  spark_poke: '火花踩好友',
  spark_return: '火花回踩',
  hired_settled: '被雇结算',
  coinbag_gold: '福袋金币',
  recall_gold: '召回金币',
  friend_care: '好友代照顾',
  friend_oneclick: '一键照顾',
  coin_bag: '福袋',
  checkin: '签到',
  mail_claim: '领邮件',
  daily_item: '每日道具',
  diary_like_try: '日志点赞',
  vip_gift: '会员礼包',
  ad_gift: '每日广告福利',
  ad_coin: '结算广告金币',
  friend_visit: '拜访好友',
  friend_poke: '好友踩踩',
  friend_pat: '摸摸好友',
  adv_gold: '冒险金币',
  adv_nogold_streak: '冒险连续零金',
  error: '异常',
};

function ReportSummaryBlock({ report }: { report: PetDayReportDto }) {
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

  const topStats = [
    { label: '学习', val: `${report.study}`, unit: '次', color: C.study },
    { label: '打工', val: `${report.work}`, unit: '次', color: C.work },
    { label: '冒险', val: `${report.adventure}`, unit: '次', color: C.adventure },
    { label: '金币', val: `${up ? '+' : '−'}${Math.abs(report.goldDelta)}`, unit: '', color: up ? C.success : C.danger },
  ];
  const rewardStats = [
    { label: '魅力', val: `+${rewardTotal(rewards, '魅力')}`, color: C.care },
    { label: '智力', val: `+${rewardTotal(rewards, '智力')}`, color: C.study },
    { label: '力量', val: `+${rewardTotal(rewards, '力量')}`, color: C.adventure },
    { label: '工分', val: `+${rewardTotal(rewards, '工分')}`, color: C.work },
  ];

  return (
    <div>
      <div className="flex items-baseline justify-between gap-2">
        <div className="text-[13px] font-semibold" style={{ color: C.ink }}>
          {headline}
        </div>
        <div className="tabular-nums shrink-0 text-[12px]" style={{ color: C.muted }}>
          {report.day}
        </div>
      </div>
      <div className="mt-2.5 grid grid-cols-4 gap-2">
        {topStats.map((s) => (
          <div key={s.label} className="rounded-[10px] px-2.5 py-2" style={{ background: C.sunken }}>
            <div className="text-[12px]" style={{ color: C.muted }}>{s.label}</div>
            <div className="tabular-nums mt-0.5 text-[14px] font-semibold" style={{ color: s.color }}>
              {s.val}
              {s.unit && <span className="ml-0.5 text-[12px] font-normal" style={{ color: C.muted }}>{s.unit}</span>}
            </div>
          </div>
        ))}
      </div>
      <div className="mt-2 grid grid-cols-4 gap-2">
        {rewardStats.map((s) => (
          <div key={s.label} className="rounded-[10px] px-2.5 py-1.5" style={{ background: C.sunken }}>
            <div className="text-[12px]" style={{ color: C.muted }}>{s.label}</div>
            <div className="tabular-nums mt-0.5 text-[13px] font-semibold" style={{ color: s.color }}>
              {s.val}
            </div>
          </div>
        ))}
      </div>
      {extras.length > 0 && (
        <div className="mt-2 text-[12px]" style={{ color: C.muted }}>
          {extras.join(' · ')}
        </div>
      )}
    </div>
  );
}

export function DiagnosticsAnalyticsSection({
  pet,
  petRuns,
}: {
  pet: PetOverviewDto;
  petRuns: TaskRunDto[];
}) {
  const [reportTab, setReportTab] = useState<'today' | 'yesterday'>('today');
  const [countersExpanded, setCountersExpanded] = useState(false);
  const [runFilter, setRunFilter] = useState<'all' | 'error'>('all');
  const [expandedRunId, setExpandedRunId] = useState<number | null>(null);

  const activeReport = reportTab === 'yesterday' && pet.yesterday ? pet.yesterday : pet.report;
  const recentReports = (pet.reports ?? []).slice(-7);
  const maxAbsGold = Math.max(1, ...recentReports.map((x) => Math.abs(x.goldDelta)));

  const shownCounters = Object.entries(pet.counters ?? {}).filter(([k, v]) => !k.includes('-') && v > 0);
  const errorRunsCount = petRuns.filter((r) => !r.ok).length;
  const visibleRuns = runFilter === 'error' ? petRuns.filter((r) => !r.ok) : petRuns;

  return (
    <>
      {/* 合并日报、最近 7 天趋势与折叠计数 */}
      <section className="pt-5">
        <div className="flex items-center justify-between gap-2 px-1 pb-2">
          <div className="ui-section-label">日报与 7 天趋势</div>
          {pet.yesterday && (
            <div className="flex items-center gap-1">
              {(
                [
                  ['today', '今日'],
                  ['yesterday', '昨日'],
                ] as const
              ).map(([k, label]) => (
                <button
                  key={k}
                  type="button"
                  onClick={() => setReportTab(k)}
                  className="rounded-full px-2.5 py-0.5 text-[12px] font-medium transition-colors"
                  style={{
                    background: reportTab === k ? `color-mix(in srgb, ${C.accent} 15%, transparent)` : C.sunken,
                    color: reportTab === k ? C.accent : C.muted,
                  }}
                >
                  {label}
                </button>
              ))}
            </div>
          )}
        </div>
        <div className="rounded-[22px] px-4 py-3.5" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          {activeReport ? (
            <ReportSummaryBlock report={activeReport} />
          ) : (
            <div className="text-[13px]" style={{ color: C.muted }}>
              今日日报尚未生成
            </div>
          )}

          {recentReports.length > 0 && (
            <div className="mt-3.5 border-t pt-3" style={{ borderColor: C.line }}>
              <div className="pb-1 text-[12px] font-medium" style={{ color: C.muted }}>
                最近 7 天
              </div>
              {recentReports.map((r) => {
                const width = Math.max(4, Math.round((Math.abs(r.goldDelta) / maxAbsGold) * 100));
                const rw = normalizeRewards(r.rewards ?? {});
                const pts = rewardTotal(rw, '工分');
                const attrs = attrTotal(rw, '');
                const busy = r.studyMinutes + r.workMinutes + r.adventureMinutes;
                return (
                  <div key={r.day} className="border-b py-1.5 last:border-b-0" style={{ borderColor: C.line }}>
                    <div className="flex items-center gap-2 text-[12px]">
                      <span className="tabular-nums w-[52px]" style={{ color: C.muted }}>
                        {r.day.slice(5)}
                      </span>
                      <span className="tabular-nums w-[84px]" style={{ color: C.muted }}>
                        学{r.study} 打{r.work} 冒{r.adventure}
                      </span>
                      <div className="h-2 flex-1 overflow-hidden rounded-full" style={{ background: C.sunken }}>
                        <div
                          className="h-full rounded-full"
                          style={{ width: `${width}%`, background: r.goldDelta >= 0 ? C.success : C.danger }}
                        />
                      </div>
                      <span className="tabular-nums w-14 text-right font-semibold" style={{ color: r.goldDelta >= 0 ? C.success : C.danger }}>
                        {r.goldDelta >= 0 ? '+' : '−'}
                        {Math.abs(r.goldDelta)}
                      </span>
                    </div>
                    {(busy > 0 || pts > 0 || attrs > 0 || r.pk > 0) && (
                      <div className="mt-0.5 flex flex-wrap gap-2 pl-[52px] text-[12px]" style={{ color: C.faint }}>
                        {busy > 0 && <span>忙 {durationMinutes(busy)}</span>}
                        {attrs > 0 && <span>属性 +{attrs}</span>}
                        {pts > 0 && <span>工分 +{pts}</span>}
                        {r.pk > 0 && <span>PK {r.pk}场赢{r.pkWin}</span>}
                      </div>
                    )}
                  </div>
                );
              })}
            </div>
          )}

          {shownCounters.length > 0 && (
            <div className="mt-3 border-t pt-2.5" style={{ borderColor: C.line }}>
              <button
                type="button"
                onClick={() => setCountersExpanded((v) => !v)}
                className="flex w-full items-center justify-between text-left text-[12px]"
              >
                <span style={{ color: C.muted }}>今日细项计数（{shownCounters.length} 项）</span>
                <span className="font-medium" style={{ color: C.accent }}>
                  {countersExpanded ? '收起' : '展开'}
                </span>
              </button>
              {countersExpanded && (
                <div className="mt-2 flex flex-wrap gap-1.5">
                  {shownCounters.map(([k, v]) => (
                    <span key={k} className="ui-pill" style={{ background: C.sunken, color: C.ink }}>
                      {COUNTER_LABELS[k] ?? k} <span className="tabular-nums">{v}</span>
                    </span>
                  ))}
                </div>
              )}
            </div>
          )}
        </div>
      </section>

      <section className="pt-5">
        <div className="flex items-center justify-between gap-2 px-1 pb-2">
          <div className="ui-section-label">执行日志</div>
          <div className="flex items-center gap-1.5">
            <button
              type="button"
              onClick={() => setRunFilter('all')}
              className="rounded-full px-2.5 py-0.5 text-[12px] font-medium transition-colors"
              style={{
                background: runFilter === 'all' ? `color-mix(in srgb, ${C.accent} 15%, transparent)` : C.sunken,
                color: runFilter === 'all' ? C.accent : C.muted,
              }}
            >
              全部 {petRuns.length}
            </button>
            <button
              type="button"
              onClick={() => setRunFilter('error')}
              className="rounded-full px-2.5 py-0.5 text-[12px] font-medium transition-colors"
              style={{
                background:
                  runFilter === 'error'
                    ? `color-mix(in srgb, ${C.danger} 16%, transparent)`
                    : C.sunken,
                color: runFilter === 'error' ? C.danger : errorRunsCount > 0 ? C.danger : C.muted,
              }}
            >
              仅异常 {errorRunsCount}
            </button>
          </div>
        </div>
        <div className="rounded-[22px] py-1" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          {visibleRuns.slice(0, 30).map((r) => {
            const isExpanded = expandedRunId === r.id;
            return (
              <button
                key={r.id}
                type="button"
                onClick={() => setExpandedRunId(isExpanded ? null : r.id)}
                className="block w-full border-b px-3.5 py-2.5 text-left transition-colors last:border-b-0"
                style={{ borderColor: C.line }}
              >
                <div className="flex items-center gap-2">
                  <span className="text-[12px] font-medium">{r.taskKey}</span>
                  <span
                    className="ui-pill !py-0.5 text-[12px]"
                    style={{
                      background: r.ok
                        ? `color-mix(in srgb, ${C.success} 14%, transparent)`
                        : `color-mix(in srgb, ${C.danger} 14%, transparent)`,
                      color: r.ok ? C.success : C.danger,
                    }}
                  >
                    {r.ok ? 'OK' : r.pending ? 'PENDING' : 'FAILED'}
                  </span>
                  <span className="tabular-nums ml-auto text-[12px]" style={{ color: C.faint }}>
                    {r.durationMs > 0 ? `${r.durationMs}ms · ` : ''}
                    {clock(r.createdAt)}
                  </span>
                </div>
                <div
                  className={`mt-1 text-[12px] ${isExpanded ? 'whitespace-pre-wrap break-all' : 'truncate'}`}
                  style={{ color: C.muted }}
                >
                  {r.detail || '—'}
                </div>
              </button>
            );
          })}
          {visibleRuns.length === 0 && (
            <div className="px-3.5 py-4 text-[12.5px]" style={{ color: C.muted }}>
              {runFilter === 'error' ? '近期没有异常执行记录' : '暂无执行日志'}
            </div>
          )}
        </div>
        <div className="mt-1.5 px-1 text-[12px]" style={{ color: C.faint }}>
          点击单条日志可展开完整详情；日常业务动态请在主页「今日动态」查看。
        </div>
      </section>
    </>
  );
}
