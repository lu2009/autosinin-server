import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { AlertTriangle, CheckCircle2, Copy, HelpCircle, X, XCircle } from 'lucide-react';
import { api, PetCatalogSnapshotDto, PetDryRunDto, PetOverviewDto } from '../../api';
import { C, attrTotal, clock, durationMinutes, friendlyError, normalizeRewards, rewardTotal } from './petUtils';
import { PetSheet, ReportCard, Ring } from './PetPrimitives';

function formatLearnedKey(key: string, catalog?: PetCatalogSnapshotDto): string {
  if (key.startsWith('adv:')) return `冒险 · ${key.slice(4)}`;
  const advMin = /^a(\d+)$/.exec(key);
  if (advMin) return `冒险 · ${advMin[1]}分钟`;
  const careerNameOf = (cid: number) => {
    const c = (catalog?.careers ?? []).find((x) => x.career === cid);
    if (c?.name?.trim()) return c.name.trim();
    const j = (catalog?.jobs ?? []).find((x) => x.career === cid && x.careerName?.trim());
    return j?.careerName?.trim() || `职业 ${cid}`;
  };
  const w2c = /^(?:w2c|c)(\d+)t(\d+)$/.exec(key);
  if (w2c) return `打工 · ${careerNameOf(Number(w2c[1]))} (${w2c[2]}分)`;
  const hc = /^hc(\d+)t(\d+)$/.exec(key);
  if (hc) return `雇佣打工 · ${careerNameOf(Number(hc[1]))} (${hc[2]}分)`;
  const w2Sub = /^w2(\d+)$/.exec(key);
  if (w2Sub) { const job = (catalog?.jobs ?? []).find((j) => j.sub === Number(w2Sub[1])); return job ? `打工 · ${job.name}` : `打工 #${w2Sub[1]}`; }
  const hSub = /^h(\d+)$/.exec(key);
  if (hSub) { const job = (catalog?.jobs ?? []).find((j) => j.sub === Number(hSub[1])); return job ? `雇佣打工 · ${job.name}` : `雇佣打工 #${hSub[1]}`; }
  const wDur = /^w(\d+)$/.exec(key);
  if (wDur) return `打工 · ${wDur[1]}分钟`;
  const sSub = /^s(\d+)$/.exec(key);
  if (sSub) { const course = (catalog?.courses ?? []).find((c) => c.sub === Number(sSub[1])); return course ? `学习 · ${course.name}` : `学习 #${sSub[1]}`; }
  return key;
}

export function DiagnosticsSheet({
  pet,
  onClose,
  onUnblock,
  onDismissAlert,
  onOpenPkSettings,
  onPkNow,
  pkPending,
  notifyGranted,
  onEnableNotify,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  onUnblock?: (target?: string) => void;
  onDismissAlert: (id: string) => void;
  onOpenPkSettings?: () => void;
  onPkNow?: () => Promise<void>;
  pkPending?: boolean;
  notifyGranted: boolean;
  onEnableNotify: () => void;
}) {
  const [checksExpanded, setChecksExpanded] = useState(false);
  const [pkError, setPkError] = useState('');
  const [snapshotExpanded, setSnapshotExpanded] = useState(false);
  const [copied, setCopied] = useState(false);
  const [opsBusy, setOpsBusy] = useState(false);
  const [opsMsg, setOpsMsg] = useState('');
  const [dryRun, setDryRun] = useState<PetDryRunDto | null>(null);

  const runOp = async (label: string, fn: () => Promise<string>) => {
    setOpsBusy(true);
    setOpsMsg(`${label}中…`);
    try {
      const msg = await fn();
      setOpsMsg(`${label}：${msg}`);
    } catch (e) {
      setOpsMsg(`${label}失败：${friendlyError(e instanceof Error ? e.message : String(e))}`);
    } finally {
      setOpsBusy(false);
    }
  };

  const nowMs = Date.now();
  const checks: { title: string; detail: string; verdict: 'ok' | 'warn' | 'fail' | 'unknown' }[] = [
    {
      title: '自动托管总开关',
      detail: pet.config.enabled ? '已开启自动托管。' : '托管已暂停，打开主页「托管中」开关即可恢复。',
      verdict: pet.config.enabled ? 'ok' : 'warn',
    },
    {
      title: '账号长连接',
      detail: pet.online ? '账号在线，协议通道正常。' : '当前离线，等待账号上线或进入运行窗口。',
      verdict: pet.online ? 'ok' : 'fail',
    },
    {
      title: '宠物身份就绪',
      detail: pet.petId ? `已读取宠物 ${pet.petName || pet.petId}。` : '尚未读取到宠物 ID，请先上线并巡检一次。',
      verdict: pet.petId ? 'ok' : 'unknown',
    },
    {
      title: '后台调度器',
      detail: pet.scheduler.running
        ? `运行中（并发 ${pet.scheduler.accountsInFlight}）。`
        : '后台调度器未运行，请检查服务端状态。',
      verdict: pet.scheduler.running ? 'ok' : 'fail',
    },
    {
      title: '最近轮次状态',
      detail:
        pet.pausedUntilMs > nowMs
          ? `手动暂停至 ${clock(pet.pausedUntilMs)}${pet.pauseReason ? `（${pet.pauseReason}）` : ''}。`
          : pet.lastError
            ? friendlyError(pet.lastError)
            : `最近动作：${pet.lastAction || '待命'}`,
      verdict: pet.pausedUntilMs > nowMs || pet.lastError ? 'warn' : 'ok',
    },
    {
      title: '每日运行窗口',
      detail: pet.windowStage
        ? `${pet.windowStage}${pet.dailyWindow ? `（${pet.dailyWindow}）` : ''}`
        : '常驻运行（未限制每日窗口）。',
      verdict: pet.windowStage && pet.windowStage.includes('休息') ? 'warn' : 'ok',
    },
    ...(pet.netStaleAtMs && pet.netStaleAtMs > 0
      ? [
          {
            title: '网络会话健康',
            detail: `连续读请求失败（自 ${clock(pet.netStaleAtMs)} 起），请检查 QQ 会话连接。`,
            verdict: 'fail' as const,
          },
        ]
      : []),
    ...((pet.feedBanUntilMs ?? 0) > nowMs || (pet.bathBanUntilMs ?? 0) > nowMs
      ? [
          {
            title: '照料写冷却（Ban）',
            detail: [
              (pet.feedBanUntilMs ?? 0) > nowMs ? `喂食冷却至 ${clock(pet.feedBanUntilMs!)}` : '',
              (pet.bathBanUntilMs ?? 0) > nowMs ? `洗澡冷却至 ${clock(pet.bathBanUntilMs!)}` : '',
            ]
              .filter(Boolean)
              .join(' · '),
            verdict: 'warn' as const,
          },
        ]
      : []),
  ];
  const passedCount = checks.filter((c) => c.verdict === 'ok').length;
  const problemCount = checks.filter((c) => c.verdict === 'fail' || c.verdict === 'warn').length;
  const unknownCount = checks.filter((c) => c.verdict === 'unknown').length;

  const runsQuery = useQuery({
    queryKey: ['pet-runs', pet.uin],
    queryFn: () => api.runs(pet.uin, 60),
    staleTime: 5000,
  });
  const adSweepQuery = useQuery({
    queryKey: ['pet-ad-sweep', pet.uin],
    queryFn: () => api.petAdSweepStatus(pet.uin),
    refetchInterval: (q) => (q.state.data?.running ? 2000 : false),
    retry: false,
  });
  const adSweep = adSweepQuery.data;
  const petRuns = (runsQuery.data ?? []).filter((r) => r.taskKey.startsWith('pet'));
  const [runFilter, setRunFilter] = useState<'all' | 'error'>('all');
  const [expandedRunId, setExpandedRunId] = useState<number | null>(null);
  const errorRunsCount = petRuns.filter((r) => !r.ok).length;
  const visibleRuns = runFilter === 'error' ? petRuns.filter((r) => !r.ok) : petRuns;
  const diagText = [
    `[AutoSinin 宠物诊断快照]`,
    `账号: ${pet.uin} (${pet.nickname || '-'}) · 宠物: ${pet.petName || '-'} (${pet.petId || '-'})`,
    `在线: ${pet.online} · 托管: ${pet.config.enabled} · 窗口: ${pet.dailyWindow || pet.windowStage || '常驻'}`,
    `调度器: running=${pet.scheduler.running}, inFlight=${pet.scheduler.accountsInFlight}, last=${pet.scheduler.lastCycleDetail || '-'}`,
    `状态: 体力=${pet.hunger} 清洁=${pet.clean} 心情=${pet.feel} 金币=${pet.gold} (起步=${pet.goldStart}, 变化=${pet.goldDelta ?? Math.round(pet.gold - pet.goldStart)})`,
    `属性: 力量=${pet.strength} 智力=${pet.intel} 魅力=${pet.charm} · 经验=${pet.expToday}/${pet.expCap} · 疲劳=${pet.fatigueMinutes}m`,
    `进行中: ${pet.pending ? `${pet.pending.kind}(${pet.pending.name || pet.pending.storyId}) external=${pet.pending.external} hired=${pet.pending.hired} employerSide=${!!pet.pending.employerSide}` : '无'}`,
    `统一台账: 共 ${(pet.ledger ?? []).length} 条（被拒 ${(pet.ledger ?? []).filter((r) => r.rejected).length} / 对账 ${(pet.ledger ?? []).filter((r) => r.reconciled).length}） · 目录缓存日=${pet.catalogCacheDay ?? -1} · 疲劳文案档=${Object.keys(pet.fatigueTextSubs ?? {}).length}`,
    `火花/摸好友: 今日摸=${(pet.patToday ?? []).length} · 火花退避=${(pet.sparkBackoffUntilMs ?? 0) > nowMs ? clock(pet.sparkBackoffUntilMs!) : '无'} · 雇佣加成表=${Object.keys(pet.hireBonusCaps ?? {}).length}项`,
    `今日日报: ${pet.report?.summary || '无'}`,
    `昨日日报: ${pet.yesterday?.summary || '无'}`,
    `PK: 今日=${pet.report?.pk ?? 0}/${pet.config.pkMaxPerDay} 胜率=${pet.report?.pkWinRate ?? 0}% 拉黑=${(pet.pkExcludedUins ?? []).length}`,
    `最近动作: ${pet.lastAction || '-'}`,
    `最近结算: ${pet.lastOutcome || '-'}`,
    `最近错误: ${pet.lastError || '无'}`,
    `最近运行记录:`,
    ...petRuns.slice(0, 10).map((r) => `  - [${r.taskKey}] ok=${r.ok} ${r.detail}`),
  ].join('\n');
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
        {/* 体检摘要与逐项核对（对齐 Autoqqpet DiagnosticsScreen） */}
        <section className="pt-4">
          <div className="flex items-center gap-4 rounded-[22px] px-4 py-4" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            <div className="relative flex h-14 w-14 shrink-0 items-center justify-center">
              <Ring
                progress={passedCount / checks.length}
                tint={problemCount === 0 && unknownCount === 0 ? C.success : C.warning}
                size={56}
              />
              <span className="aev-tnum text-[12px] font-semibold">
                {passedCount}/{checks.length}
              </span>
            </div>
            <div className="min-w-0 flex-1">
              <div className="text-[15px] font-semibold">
                {problemCount > 0
                  ? `有 ${problemCount} 项需要留意`
                  : unknownCount > 0
                    ? `有 ${unknownCount} 项暂时判断不了`
                    : '一切正常'}
              </div>
              <div className="mt-0.5 text-[12px]" style={{ color: C.muted }}>
                {problemCount > 0 && unknownCount > 0
                  ? `另有 ${unknownCount} 项暂时判断不了，逐项写在下面。`
                  : problemCount > 0
                    ? '逐项原因和处理办法写在下面。'
                    : unknownCount > 0
                      ? '缺的数据有了才能判断，逐项写在下面。'
                      : `全部 ${checks.length} 项通过。`}
              </div>
            </div>
          </div>

          <div className="flex items-center justify-between px-1 pb-2 pt-4">
            <div className="aev-section-label">体检明细</div>
            <button type="button" onClick={() => setChecksExpanded((v) => !v)} className="text-[12px] font-medium" style={{ color: C.accent }}>
              {checksExpanded ? '收起通过项' : problemCount === 0 && unknownCount === 0 ? `展开全部 ${checks.length} 项` : `显示全部 ${checks.length} 项`}
            </button>
          </div>
          {(checksExpanded || problemCount > 0 || unknownCount > 0) && (
          <div className="rounded-[20px] px-4 py-1" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            {(checksExpanded ? checks : checks.filter((c) => c.verdict !== 'ok')).map((ch) => {
              const Icon =
                ch.verdict === 'ok'
                  ? CheckCircle2
                  : ch.verdict === 'warn'
                    ? AlertTriangle
                    : ch.verdict === 'fail'
                      ? XCircle
                      : HelpCircle;
              const tint =
                ch.verdict === 'ok'
                  ? C.success
                  : ch.verdict === 'warn'
                    ? C.warning
                    : ch.verdict === 'fail'
                      ? C.danger
                      : C.muted;
              return (
                <div key={ch.title} className="flex items-start gap-2.5 border-b py-2.5 last:border-b-0" style={{ borderColor: C.line }}>
                  <Icon className="mt-0.5 h-4 w-4 shrink-0" style={{ color: tint }} />
                  <div className="min-w-0 flex-1">
                    <div className="text-[13px] font-medium">{ch.title}</div>
                    <div className="mt-0.5 text-[12px]" style={{ color: C.muted }}>{ch.detail}</div>
                  </div>
                </div>
              );
            })}
          </div>
          )}
        </section>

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
          <div className="mt-2.5 flex items-center gap-2">
            <button
              type="button"
              onClick={() => setSnapshotExpanded((v) => !v)}
              className="rounded-full px-3 py-1.5 text-[12px] font-medium"
              style={{ background: C.sunken, color: C.ink }}
            >
              {snapshotExpanded ? '收起全文' : '查看可复制快照'}
            </button>
            <button
              type="button"
              onClick={() => {
                void navigator.clipboard?.writeText(diagText);
                setCopied(true);
                window.setTimeout(() => setCopied(false), 1800);
              }}
              className="inline-flex items-center gap-1 rounded-full px-3 py-1.5 text-[12px] font-medium"
              style={{ background: C.sunken, color: copied ? C.success : C.accent }}
            >
              <Copy className="h-3.5 w-3.5" />
              {copied ? '已复制' : '复制全文'}
            </button>
          </div>
          {snapshotExpanded && (
            <pre
              className="mt-2 max-h-[260px] overflow-auto rounded-[14px] p-3 text-[11px] leading-relaxed"
              style={{ background: C.sunken, color: C.ink }}
            >
              {diagText}
            </pre>
          )}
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
                const rw = normalizeRewards(r.rewards ?? {});
                const pts = rewardTotal(rw, '工分');
                const attrs = attrTotal(rw, '');
                const busy = r.studyMinutes + r.workMinutes + r.adventureMinutes;
                return (
                  <div key={r.day} className="border-b py-2 last:border-b-0" style={{ borderColor: C.line }}>
                    <div className="flex items-center gap-2 text-[12px]">
                      <span className="aev-tnum w-[56px]" style={{ color: C.muted }}>
                        {r.day.slice(5)}
                      </span>
                      <span className="aev-tnum w-[84px]" style={{ color: C.muted }}>
                        学{r.study} 打{r.work} 冒{r.adventure}
                      </span>
                      <div className="h-2 flex-1 overflow-hidden rounded-full" style={{ background: C.sunken }}>
                        <div
                          className="h-full rounded-full"
                          style={{ width: `${width}%`, background: r.goldDelta >= 0 ? C.success : C.danger }}
                        />
                      </div>
                      <span className="aev-tnum w-14 text-right font-semibold" style={{ color: r.goldDelta >= 0 ? C.success : C.danger }}>
                        {r.goldDelta >= 0 ? '+' : '−'}
                        {Math.abs(r.goldDelta)}
                      </span>
                    </div>
                    {(busy > 0 || pts > 0 || attrs > 0 || r.pk > 0) && (
                      <div className="mt-0.5 flex flex-wrap gap-2 pl-[56px] text-[11px]" style={{ color: C.faint }}>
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
            <div>
              台账：{(pet.ledger ?? []).length} 条 · 目录缓存日：{pet.catalogCacheDay ?? -1} · 疲劳文案档：{Object.keys(pet.fatigueTextSubs ?? {}).length} · 今日摸好友：{(pet.patToday ?? []).length}
            </div>
          </div>
        </section>

        <section className="pt-5">
          <div className="aev-section-label px-1 pb-2">快捷运维与决策预演</div>
          <div className="rounded-[22px] px-4 py-3 text-[13px]" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                disabled={opsBusy || !pet.online}
                className="aev-pill cursor-pointer disabled:opacity-45"
                style={{ background: C.sunken, color: C.accent }}
                onClick={() =>
                  runOp('决策预演', async () => {
                    const res = await api.petPlan(pet.uin);
                    setDryRun(res);
                    return `${res.kind}${res.optionName ? `「${res.optionName}」` : ''} — ${res.reason}`;
                  })
                }
              >
                决策预演 (Dry-Run)
              </button>
              <button
                type="button"
                disabled={opsBusy || !pet.online}
                className="aev-pill cursor-pointer disabled:opacity-45"
                style={{ background: C.sunken, color: C.ink }}
                onClick={() => runOp('手动照料', async () => (await api.petCare(pet.uin)).message)}
              >
                手动照料
              </button>
              <button
                type="button"
                disabled={opsBusy}
                className="aev-pill cursor-pointer disabled:opacity-45"
                style={{ background: C.sunken, color: C.ink }}
                onClick={() =>
                  runOp('重置照料冷却', async () => {
                    await api.petResetCare(pet.uin);
                    return '已清除连拒与 Ban 冷却';
                  })
                }
              >
                清照料冷却
              </button>
              <button
                type="button"
                disabled={opsBusy}
                className="aev-pill cursor-pointer disabled:opacity-45"
                style={{ background: C.sunken, color: C.ink }}
                onClick={() =>
                  runOp('重置排班游标', async () => {
                    await api.petResetSchedule(pet.uin);
                    return '游标与轮次已归零';
                  })
                }
              >
                重置排班
              </button>
              <button
                type="button"
                disabled={opsBusy || !pet.online}
                className="aev-pill cursor-pointer disabled:opacity-45"
                style={{ background: C.sunken, color: C.ink }}
                onClick={() => runOp('取消雇佣', async () => (await api.petCancelHire(pet.uin)).message)}
              >
                取消雇佣
              </button>
              <button
                type="button"
                disabled={opsBusy || !pet.online}
                className="aev-pill cursor-pointer disabled:opacity-45"
                style={{ background: C.sunken, color: C.ink }}
                onClick={() => runOp('领福袋', async () => (await api.petClaimCoinBags(pet.uin)).message)}
              >
                立刻领福袋
              </button>
              <button
                type="button"
                disabled={opsBusy || !pet.online}
                className="aev-pill cursor-pointer disabled:opacity-45"
                style={{ background: C.sunken, color: C.ink }}
                onClick={() => runOp('领信箱', async () => (await api.petClaimMail(pet.uin)).message)}
              >
                立刻领信箱
              </button>
              <button
                type="button"
                disabled={opsBusy || !pet.online}
                className="aev-pill cursor-pointer disabled:opacity-45"
                style={{ background: C.sunken, color: C.ink }}
                onClick={() =>
                  runOp('刷新火花', async () => {
                    const rows = await api.petRefreshSparks(pet.uin);
                    return `已拉取 ${rows.length} 条火花`;
                  })
                }
              >
                刷新火花
              </button>
              <button
                type="button"
                disabled={opsBusy || !pet.online}
                className="aev-pill cursor-pointer disabled:opacity-45"
                style={{ background: C.sunken, color: C.ink }}
                onClick={() => runOp('每日广告福利', async () => (await api.petClaimAdGift(pet.uin)).message)}
              >
                领每日广告福利
              </button>
            </div>
            {dryRun && (
              <div className="mt-2.5 rounded-xl px-3 py-2 text-[12px]" style={{ background: C.sunken, color: C.ink }}>
                预演结果：<b>{dryRun.kind}</b> {dryRun.optionName ? `「${dryRun.optionName}」` : ''}（疲劳 {dryRun.fatigueMinutes}m · 降效 {dryRun.penalizedCount} 档）— {dryRun.reason}
              </div>
            )}
            {opsMsg && (
              <div className="mt-2 text-[12px]" style={{ color: C.muted }}>
                {opsMsg}
              </div>
            )}
          </div>
        </section>

        <section className="pt-5">
          <div className="aev-section-label px-1 pb-2">历史结算广告补领（rewardType 60）</div>
          <div className="rounded-[22px] px-4 py-3 text-[13px]" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="text-[12px]" style={{ color: C.muted }}>
                {adSweep?.running
                  ? adSweep.current || '正在扫描并补领历史结算广告…'
                  : adSweep?.stop
                    ? `上次结果：${adSweep.stop}`
                    : '从《出门记录》断点续扫未领取的结算广告奖励（纯协议直发）'}
              </div>
              <div className="flex flex-wrap gap-2">
                {adSweep?.running ? (
                  <button
                    type="button"
                    className="aev-pill cursor-pointer"
                    style={{ background: C.danger, color: '#fff' }}
                    onClick={() =>
                      runOp('停止历史广告补领', async () => {
                        const r = await api.petAdSweepStop(pet.uin);
                        void adSweepQuery.refetch();
                        return r.message;
                      })
                    }
                  >
                    停止补领
                  </button>
                ) : (
                  <>
                    <button
                      type="button"
                      disabled={opsBusy || !pet.online}
                      className="aev-pill cursor-pointer disabled:opacity-45"
                      style={{ background: C.sunken, color: C.accent }}
                      onClick={() =>
                        runOp('历史广告补领（打工）', async () => {
                          const r = await api.petAdSweepStart(pet.uin, { kind: 'work' });
                          void adSweepQuery.refetch();
                          return r.message;
                        })
                      }
                    >
                      补领历史打工广告
                    </button>
                    <button
                      type="button"
                      disabled={opsBusy || !pet.online}
                      className="aev-pill cursor-pointer disabled:opacity-45"
                      style={{ background: C.sunken, color: C.ink }}
                      onClick={() =>
                        runOp('历史广告补领（全部）', async () => {
                          const r = await api.petAdSweepStart(pet.uin, { kind: 'all' });
                          void adSweepQuery.refetch();
                          return r.message;
                        })
                      }
                    >
                      扫描全部记录
                    </button>
                  </>
                )}
              </div>
            </div>
            {adSweep && (adSweep.running || adSweep.scanned > 0 || adSweep.done > 0 || adSweep.pending > 0) && (
              <div className="mt-2.5 space-y-1.5">
                {adSweep.total > 0 && (
                  <div className="h-1.5 w-full overflow-hidden rounded-full" style={{ background: C.sunken }}>
                    <div
                      className="h-full rounded-full transition-all"
                      style={{
                        width: `${Math.min(100, Math.round((adSweep.done / Math.max(1, adSweep.total)) * 100))}%`,
                        background: C.accent,
                      }}
                    />
                  </div>
                )}
                <div className="tabular-nums flex flex-wrap gap-x-3 gap-y-1 text-[12px]" style={{ color: C.muted }}>
                  <span>已扫描 {adSweep.scanned}</span>
                  <span>进度 {adSweep.done}/{adSweep.total}</span>
                  <span style={{ color: C.accent }}>成功 {adSweep.ok}</span>
                  <span>已领过/被拒 {adSweep.refused}</span>
                  <span>跳过 {adSweep.skippedDone}</span>
                  {adSweep.failed > 0 && <span style={{ color: C.danger }}>失败 {adSweep.failed}</span>}
                  {adSweep.pending > 0 && <span>待补 {adSweep.pending}</span>}
                </div>
              </div>
            )}
          </div>
        </section>

        <section className="pt-5">
          <div className="aev-section-label px-1 pb-2">计数</div>
          {(() => {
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
            const shownCounters = Object.entries(pet.counters ?? {}).filter(
              ([k, v]) => !k.includes('-') && v > 0,
            );
            return (
              <div className="flex flex-wrap gap-1.5">
                {shownCounters.map(([k, v]) => (
                  <span key={k} className="aev-pill" style={{ background: C.sunken, color: C.ink }}>
                    {COUNTER_LABELS[k] ?? k} <span className="aev-tnum">{v}</span>
                  </span>
                ))}
                {shownCounters.length === 0 && (
                  <span className="text-[13px]" style={{ color: C.muted }}>
                    今天还没有计数
                  </span>
                )}
              </div>
            );
          })()}
        </section>

        <section className="pt-5">
          <div className="flex items-center justify-between px-1 pb-2">
            <span className="aev-section-label">PK</span>
            <div className="flex items-center gap-3">
              <button
                type="button"
                disabled={!pet.online || pkPending}
                onClick={async () => {
                  setPkError('');
                  try {
                    await onPkNow?.();
                  } catch (e) {
                    setPkError(e instanceof Error ? e.message : String(e));
                  }
                }}
                className="rounded-full px-2.5 py-1 text-[12px] font-medium disabled:opacity-50"
                style={{ background: C.sunken, color: C.ink }}
              >
                {pkPending ? 'PK 中…' : '打一场 PK'}
              </button>
              {onOpenPkSettings && (
                <button
                  type="button"
                  onClick={onOpenPkSettings}
                  className="text-[12px] font-medium"
                  style={{ color: C.accent }}
                >
                  去设置 · PK
                </button>
              )}
            </div>
          </div>
          {pkError && (
            <div className="mb-2 rounded-xl px-3 py-2 text-[12px]" style={{ background: `color-mix(in srgb, ${C.danger} 10%, transparent)`, color: C.danger }}>
              {pkError}
            </div>
          )}
          <div className="rounded-[22px] px-4 py-3" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            {(() => {
              const ownPower = pet.strength + pet.intel + pet.charm;
              const maxEnemyPower = ownPower > 0 ? Math.floor((ownPower * pet.config.pkMarginPct) / 100) : 0;
              return (
                <div className="flex items-end justify-between gap-2">
                  <div>
                    <div className="text-[12px]" style={{ color: C.muted }}>
                      今日胜率 · 已打 {pet.report.pk ?? 0}/{pet.config.pkMaxPerDay} 场
                    </div>
                    <div className="aev-tnum text-[24px] font-semibold">{pet.report.pkWinRate ?? 0}%</div>
                  </div>
                  <div className="text-right text-[12px]" style={{ color: C.muted }}>
                    <div>{pet.report.pkWin ?? 0} 胜 / {pet.report.pkLoss ?? 0} 负</div>
                    {ownPower > 0 && (
                      <div className="aev-tnum mt-0.5">
                        我方战力 {ownPower} · 挑 ≤{maxEnemyPower}
                      </div>
                    )}
                  </div>
                </div>
              );
            })()}

            {(pet.pkHistory ?? []).slice(-10).reverse().map((r) => {
              const rewardText = Object.entries(r.rewards ?? {})
                .filter(([, v]) => v !== 0)
                .map(([k, v]) => `${k}${v > 0 ? `+${v}` : v}`)
                .join(' ');
              return (
                <div key={`${r.uin}-${r.atMs}`} className="mt-2 flex items-center gap-2 border-t pt-2 text-[12px]" style={{ borderColor: C.line }}>
                  <span
                    className="aev-pill shrink-0"
                    style={{
                      background: r.won ? `color-mix(in srgb, ${C.success} 14%, transparent)` : `color-mix(in srgb, ${C.danger} 14%, transparent)`,
                      color: r.won ? C.success : C.danger,
                    }}
                  >
                    {r.won == null ? '?' : r.won ? '胜' : '负'}
                  </span>
                  <div className="min-w-0 flex-1">
                    <div className="truncate font-medium">{r.name || r.uin}</div>
                    {(r.title || rewardText) && (
                      <div className="truncate text-[11px]" style={{ color: C.muted }}>
                        {[r.title, rewardText].filter(Boolean).join(' · ')}
                      </div>
                    )}
                  </div>
                  <span className="aev-tnum shrink-0" style={{ color: C.muted }}>
                    {r.power}
                  </span>
                  <span className="aev-tnum shrink-0" style={{ color: C.faint }}>
                    {clock(r.atMs)}
                  </span>
                </div>
              );
            })}
            {(pet.pkHistory ?? []).length === 0 && (
              <div className="mt-2 text-[12px]" style={{ color: C.muted }}>
                还没有 PK 记录
              </div>
            )}
            {(pet.pkExcludedUins ?? []).length > 0 && (
              <div className="mt-3 border-t pt-2" style={{ borderColor: C.line }}>
                <div className="text-[12px]" style={{ color: C.muted }}>
                  已拉黑 {pet.pkExcludedUins.length} 人（点击解除）
                </div>
                <div className="mt-1 flex flex-wrap gap-1.5">
                  {pet.pkExcludedUins.map((u) => {
                    const nick = (pet.pkHistory ?? []).find((h) => h.uin === u)?.name;
                    return (
                      <button key={u} type="button" className="aev-pill" style={{ background: C.sunken, color: C.ink }} onClick={() => onUnblock?.(u)}>
                        {nick ? `${nick} (${u})` : u} · 解除
                      </button>
                    );
                  })}
                </div>
                <button type="button" className="mt-2 text-[12px]" style={{ color: C.accent }} onClick={() => onUnblock?.()}>
                  清空名单
                </button>
              </div>
            )}
          </div>
        </section>

        {Object.keys(pet.learned ?? {}).length > 0 && (
          <section className="pt-5">
            <div className="aev-section-label px-1 pb-2">收益学习（单次实收均值）</div>
            <div className="rounded-[22px] px-4 py-2 text-[12px]" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
              {Object.entries(pet.learned ?? {})
                .sort((a, b) => b[1].count - a[1].count)
                .slice(0, 8)
                .map(([k, s]) => {
                  const avgGold = s.count > 0 ? Math.round(s.gold / s.count) : 0;
                  const avgPts = s.count > 0 ? Math.round(s.points / s.count) : 0;
                  const avgAttr = s.count > 0 ? Math.round(s.attr / s.count) : 0;
                  const parts: string[] = [];
                  if (avgGold > 0) parts.push(`金 ${avgGold}`);
                  if (avgPts > 0) parts.push(`分 ${avgPts}`);
                  if (avgAttr > 0) parts.push(`属 +${avgAttr}`);
                  if (parts.length === 0) parts.push('金 0');
                  return <div key={k} title={k} className="flex items-center gap-2 border-b py-1.5 last:border-b-0" style={{ borderColor: C.line }}><span className="min-w-0 flex-1 truncate font-medium">{formatLearnedKey(k, pet.catalog)}</span><span className="aev-tnum shrink-0" style={{ color: C.faint }}>×{s.count}</span><span className="aev-tnum shrink-0" style={{ color: C.muted }}>{parts.join(' · ')}</span></div>;
                })}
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
                    {formatLearnedKey(s.key, pet.catalog)} 金{s.lastGold}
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
          <div className="flex items-center justify-between gap-2 px-1 pb-2">
            <div className="aev-section-label">执行日志</div>
            <div className="flex items-center gap-1.5">
              <button
                type="button"
                onClick={() => setRunFilter('all')}
                className="rounded-full px-2.5 py-0.5 text-[11.5px] font-medium transition-colors"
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
                className="rounded-full px-2.5 py-0.5 text-[11.5px] font-medium transition-colors"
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
                      className="aev-pill !py-0.5 text-[11px]"
                      style={{
                        background: r.ok
                          ? `color-mix(in srgb, ${C.success} 14%, transparent)`
                          : `color-mix(in srgb, ${C.danger} 14%, transparent)`,
                        color: r.ok ? C.success : C.danger,
                      }}
                    >
                      {r.ok ? 'OK' : r.pending ? 'PENDING' : 'FAILED'}
                    </span>
                    <span className="aev-tnum ml-auto text-[11.5px]" style={{ color: C.faint }}>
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
          <div className="mt-1.5 px-1 text-[11.5px]" style={{ color: C.faint }}>
            点击单条日志可展开完整详情；日常业务动态请在主页「今日动态」查看。
          </div>
        </section>
      </div>
    </PetSheet>
  );
}
