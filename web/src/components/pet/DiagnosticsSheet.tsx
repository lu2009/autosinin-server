import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { AlertTriangle, CheckCircle2, Copy, HelpCircle, X, XCircle } from 'lucide-react';
import { api, PetOverviewDto } from '../../api';
import { C, clock, friendlyError } from './petUtils';
import { PetSheet, Ring } from './PetPrimitives';
import { DiagnosticsOpsSection } from './DiagnosticsOpsSection';
import { DiagnosticsAnalyticsSection } from './DiagnosticsAnalyticsSection';

export function DiagnosticsSheet({
  pet,
  onClose,
  onDismissAlert,
  notifyGranted,
  onEnableNotify,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  onDismissAlert: (id: string) => void;
  notifyGranted: boolean;
  onEnableNotify: () => void;
}) {
  const [checksExpanded, setChecksExpanded] = useState(false);
  const [snapshotExpanded, setSnapshotExpanded] = useState(false);
  const [copied, setCopied] = useState(false);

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
  const petRuns = (runsQuery.data ?? []).filter((r) => r.taskKey.startsWith('pet'));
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
        <DiagnosticsOpsSection pet={pet} />
        <DiagnosticsAnalyticsSection pet={pet} petRuns={petRuns} />
      </div>
    </PetSheet>
  );
}
