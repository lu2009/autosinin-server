import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { AlertTriangle, Bell, Copy, Send, X, XCircle } from 'lucide-react';
import { api, PetOverviewDto } from '../../api';
import { useToast } from '../../hooks/useToast';
import { queryKeys } from '../../lib/queryKeys';
import { C, clock, friendlyError } from './petUtils';
import { PetSheet } from './PetPrimitives';
import { DiagnosticsOpsSection } from './DiagnosticsOpsSection';
import { DiagnosticsAnalyticsSection } from './DiagnosticsAnalyticsSection';

async function copyTextSafe(text: string): Promise<boolean> {
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text);
      return true;
    }
  } catch {
    // fallback below for HTTP LAN / WebView
  }
  try {
    const el = document.createElement('textarea');
    el.value = text;
    el.setAttribute('readonly', '');
    el.style.position = 'fixed';
    el.style.opacity = '0';
    document.body.appendChild(el);
    el.select();
    const ok = document.execCommand('copy');
    document.body.removeChild(el);
    return ok;
  } catch {
    return false;
  }
}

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
  const [copied, setCopied] = useState(false);
  const [testingNotify, setTestingNotify] = useState(false);
  const showToast = useToast();

  const handleTestWebhook = async () => {
    if (testingNotify) return;
    setTestingNotify(true);
    try {
      const res = await api.testNotify(pet.config.notifyWebhookUrl);
      showToast(res.message, res.ok ? 'success' : 'error');
    } catch (err) {
      showToast(err instanceof Error ? err.message : '测试推送失败', 'error');
    } finally {
      setTestingNotify(false);
    }
  };

  const nowMs = Date.now();
  const issues: { title: string; detail: string; severity: 'warn' | 'fail' }[] = [
    ...(!pet.config.enabled
      ? [{ title: '自动托管已暂停', detail: '打开主页「托管中」开关即可恢复。', severity: 'warn' as const }]
      : []),
    ...(!pet.online
      ? [{ title: '账号离线', detail: '当前离线，等待账号上线或进入运行窗口。', severity: 'fail' as const }]
      : []),
    ...(!pet.petId
      ? [{ title: '尚未读取到宠物身份', detail: '请先上线并等待巡检一次。', severity: 'warn' as const }]
      : []),
    ...(!pet.scheduler?.running
      ? [{ title: '后台调度器未运行', detail: '请检查服务端状态。', severity: 'fail' as const }]
      : []),
    ...(pet.netStaleAtMs && pet.netStaleAtMs > 0
      ? [
          {
            title: '网络会话异常',
            detail: `连续读请求失败（自 ${clock(pet.netStaleAtMs)} 起），请检查 QQ 会话连接。`,
            severity: 'fail' as const,
          },
        ]
      : []),
    ...(pet.pausedUntilMs > nowMs
      ? [
          {
            title: '手动暂停中',
            detail: `暂停至 ${clock(pet.pausedUntilMs)}${pet.pauseReason ? `（${pet.pauseReason}）` : ''}。`,
            severity: 'warn' as const,
          },
        ]
      : []),
    ...(pet.lastError
      ? [{ title: '最近轮次报错', detail: friendlyError(pet.lastError), severity: 'warn' as const }]
      : []),
    ...(pet.windowStage && pet.windowStage.includes('休息')
      ? [
          {
            title: '处于休息窗口',
            detail: `${pet.windowStage}${pet.dailyWindow ? `（${pet.dailyWindow}）` : ''}`,
            severity: 'warn' as const,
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
            severity: 'warn' as const,
          },
        ]
      : []),
  ];

  const runsQuery = useQuery({
    queryKey: queryKeys.petRuns(pet.uin),
    queryFn: () => api.runs(pet.uin, 60),
    staleTime: 5000,
  });
  const petRuns = (runsQuery.data ?? []).filter((r) => r.taskKey.startsWith('pet'));
  const diagText = [
    `[AutoSinin 宠物诊断快照]`,
    `账号: ${pet.uin} (${pet.nickname || '-'}) · 宠物: ${pet.petName || '-'} (${pet.petId || '-'})`,
    `在线: ${pet.online} · 托管: ${pet.config.enabled} · 窗口: ${pet.dailyWindow || pet.windowStage || '常驻'}`,
    `调度器: running=${pet.scheduler?.running ?? false}, inFlight=${pet.scheduler?.accountsInFlight ?? 0}, last=${pet.scheduler?.lastCycleDetail || '-'}`,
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
      subtitle="调度状态 · 日报趋势 · 执行日志"
      onClose={onClose}
      headerActions={
        <div className="flex flex-wrap items-center justify-end gap-1.5">
          <button
            type="button"
            onClick={async () => {
              const ok = await copyTextSafe(diagText);
              if (ok) {
                setCopied(true);
                window.setTimeout(() => setCopied(false), 1800);
              }
            }}
            className="inline-flex cursor-pointer items-center gap-1 rounded-full px-2.5 py-1.5 text-[12px] font-medium"
            style={{ background: C.sunken, color: copied ? C.success : C.ink }}
          >
            <Copy className="h-3.5 w-3.5" />
            {copied ? '已复制' : '复制诊断'}
          </button>
          <button
            type="button"
            onClick={onEnableNotify}
            className="inline-flex cursor-pointer items-center gap-1 rounded-full px-2.5 py-1.5 text-[12px] font-medium"
            style={{ background: C.sunken, color: notifyGranted ? C.ink : C.accent }}
          >
            <Bell className="h-3.5 w-3.5" />
            {notifyGranted ? '测试本地通知' : '开启本地通知'}
          </button>
          <button
            type="button"
            disabled={testingNotify}
            onClick={() => void handleTestWebhook()}
            className="inline-flex cursor-pointer items-center gap-1 rounded-full px-2.5 py-1.5 text-[12px] font-medium disabled:opacity-50"
            style={{ background: C.sunken, color: C.ink }}
          >
            <Send className="h-3.5 w-3.5" />
            {testingNotify ? '发送中…' : '测试微信推送'}
          </button>
        </div>
      }
    >
      <div className="tabular-nums ui-scroll flex-1 overflow-y-auto px-5 pb-10">
        {issues.length > 0 && (
          <section className="pt-4">
            <div className="ui-section-label px-1 pb-2">需要留意（{issues.length}）</div>
            <div className="rounded-[20px] px-4 py-1" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
              {issues.map((it) => {
                const Icon = it.severity === 'fail' ? XCircle : AlertTriangle;
                const tint = it.severity === 'fail' ? C.danger : C.warning;
                return (
                  <div key={it.title} className="flex items-start gap-2.5 border-b py-2.5 last:border-b-0" style={{ borderColor: C.line }}>
                    <Icon className="mt-0.5 h-4 w-4 shrink-0" style={{ color: tint }} />
                    <div className="min-w-0 flex-1">
                      <div className="text-[13px] font-medium">{it.title}</div>
                      <div className="mt-0.5 text-[12px]" style={{ color: C.muted }}>{it.detail}</div>
                    </div>
                  </div>
                );
              })}
            </div>
          </section>
        )}

        {(pet.alerts ?? []).length > 0 && (
          <section className="pt-4">
            <div className="ui-section-label px-1 pb-2">提醒</div>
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

        <DiagnosticsOpsSection pet={pet} />
        <DiagnosticsAnalyticsSection pet={pet} petRuns={petRuns} />
      </div>
    </PetSheet>
  );
}