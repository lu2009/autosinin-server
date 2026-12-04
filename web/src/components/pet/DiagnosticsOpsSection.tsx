import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { api, PetDryRunDto, PetOverviewDto } from '../../api';
import { queryKeys } from '../../lib/queryKeys';
import { C, clock, friendlyError } from './petUtils';

export function DiagnosticsOpsSection({ pet }: { pet: PetOverviewDto }) {
  const [toolsExpanded, setToolsExpanded] = useState(false);
  const [opsBusy, setOpsBusy] = useState(false);
  const [opsMsg, setOpsMsg] = useState('');
  const [dryRun, setDryRun] = useState<PetDryRunDto | null>(null);

  const adSweepQuery = useQuery({
    queryKey: queryKeys.petAdSweep(pet.uin),
    queryFn: () => api.petAdSweepStatus(pet.uin),
    enabled: toolsExpanded,
    refetchInterval: (q) => (toolsExpanded && q.state.data?.running ? 2000 : false),
    retry: false,
  });
  const adSweep = adSweepQuery.data;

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

  const quickOps: Array<{
    label: string;
    opName: string;
    accent?: boolean;
    needOnline?: boolean;
    run: () => Promise<string>;
  }> = [
    {
      label: '决策预演 (Dry-Run)',
      opName: '决策预演',
      accent: true,
      needOnline: true,
      run: async () => {
        const res = await api.petPlan(pet.uin);
        setDryRun(res);
        return `${res.kind}${res.optionName ? `「${res.optionName}」` : ''} — ${res.reason}`;
      },
    },
    {
      label: '清照料冷却',
      opName: '重置照料冷却',
      run: async () => {
        await api.petResetCare(pet.uin);
        return '已清除连拒与 Ban 冷却';
      },
    },
    {
      label: '取消雇佣',
      opName: '取消雇佣',
      needOnline: true,
      run: async () => (await api.petCancelHire(pet.uin)).message,
    },
  ];

  return (
    <>
      <section className="pt-4">
        <div className="ui-section-label px-1 pb-2">调度</div>
        <div className="rounded-[22px] px-4 py-3 text-[13px]" style={{ background: C.surface, border: `1px solid ${C.line}`, color: C.muted }}>
          <div>调度器：{pet.scheduler?.running ? '运行中' : '已停'} · 并行 {pet.scheduler?.accountsInFlight ?? 0}</div>
          <div>长连接：{pet.online ? '在线' : '离线'} · {pet.dailyWindow || pet.windowStage || '常驻'}</div>
          <div>下一轮：{pet.nextWakeAtMs > 0 ? clock(pet.nextWakeAtMs) : '—'} · 最近：{pet.scheduler?.lastCycleDetail || 'idle'}</div>
          <div>最近动作：{pet.lastAction || '—'}</div>
          <div>最近结算：{pet.lastOutcome || '—'}</div>
          <div style={{ color: pet.lastError ? C.danger : C.muted }}>
            最近错误：{pet.lastError ? friendlyError(pet.lastError) : '—'}
          </div>
        </div>
      </section>

      <section className="pt-4">
        <div className="rounded-[22px] px-4 py-3 text-[13px]" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          <button
            type="button"
            onClick={() => setToolsExpanded((v) => !v)}
            className="flex w-full cursor-pointer items-center justify-between text-left"
          >
            <div>
              <span className="font-medium">维护工具</span>
              <span className="ml-2 text-[12px]" style={{ color: C.faint }}>
                决策预演 · 清冷却 · 取消雇佣 · 补领历史广告
              </span>
            </div>
            <span className="shrink-0 text-[12px] font-medium" style={{ color: C.accent }}>
              {toolsExpanded ? '收起' : '展开'}
            </span>
          </button>

          {toolsExpanded && (
            <div className="mt-3 space-y-3 border-t pt-3" style={{ borderColor: C.line }}>
              <div className="flex flex-wrap gap-2">
                {quickOps.map((op) => (
                  <button
                    key={op.label}
                    type="button"
                    disabled={opsBusy || (op.needOnline && !pet.online)}
                    className="ui-pill cursor-pointer disabled:opacity-45"
                    style={{ background: C.sunken, color: op.accent ? C.accent : C.ink }}
                    onClick={() => void runOp(op.opName, op.run)}
                  >
                    {op.label}
                  </button>
                ))}
              </div>
              {dryRun && (
                <div className="rounded-xl px-3 py-2 text-[12px]" style={{ background: C.sunken, color: C.ink }}>
                  预演结果：<b>{dryRun.kind}</b> {dryRun.optionName ? `「${dryRun.optionName}」` : ''}（疲劳 {dryRun.fatigueMinutes}m · 降效 {dryRun.penalizedCount} 档）— {dryRun.reason}
                </div>
              )}
              {opsMsg && (
                <div className="text-[12px]" style={{ color: C.muted }}>
                  {opsMsg}
                </div>
              )}

              <div className="border-t pt-3" style={{ borderColor: C.line }}>
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="text-[12px]" style={{ color: C.muted }}>
                    {adSweep?.running
                      ? adSweep.current || '正在扫描并补领历史结算广告…'
                      : adSweep?.stop
                        ? `历史广告补领：${adSweep.stop}`
                        : '历史结算广告补领（断点续扫未领旧账）'}
                  </div>
                  <div className="flex flex-wrap gap-2">
                    {adSweep?.running ? (
                      <button
                        type="button"
                        className="ui-pill cursor-pointer"
                        style={{ background: C.danger, color: '#fff' }}
                        onClick={() =>
                          void runOp('停止历史广告补领', async () => {
                            const r = await api.petAdSweepStop(pet.uin);
                            void adSweepQuery.refetch();
                            return r.message;
                          })
                        }
                      >
                        停止补领
                      </button>
                    ) : (
                      <button
                        type="button"
                        disabled={opsBusy || !pet.online}
                        className="ui-pill cursor-pointer disabled:opacity-45"
                        style={{ background: C.sunken, color: C.accent }}
                        onClick={() =>
                          void runOp('历史广告补领（打工）', async () => {
                            const r = await api.petAdSweepStart(pet.uin, { kind: 'work' });
                            void adSweepQuery.refetch();
                            return r.message;
                          })
                        }
                      >
                        补领打工广告
                      </button>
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
            </div>
          )}
        </div>
      </section>
    </>
  );
}
