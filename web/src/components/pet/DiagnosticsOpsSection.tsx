import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { api, PetDryRunDto, PetOverviewDto } from '../../api';
import { C, clock, friendlyError } from './petUtils';

export function DiagnosticsOpsSection({ pet }: { pet: PetOverviewDto }) {
  const [opsBusy, setOpsBusy] = useState(false);
  const [opsMsg, setOpsMsg] = useState('');
  const [dryRun, setDryRun] = useState<PetDryRunDto | null>(null);

  const adSweepQuery = useQuery({
    queryKey: ['pet-ad-sweep', pet.uin],
    queryFn: () => api.petAdSweepStatus(pet.uin),
    refetchInterval: (q) => (q.state.data?.running ? 2000 : false),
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
    { label: '手动照料', opName: '手动照料', needOnline: true, run: async () => (await api.petCare(pet.uin)).message },
    {
      label: '清照料冷却',
      opName: '重置照料冷却',
      run: async () => {
        await api.petResetCare(pet.uin);
        return '已清除连拒与 Ban 冷却';
      },
    },
    {
      label: '重置排班',
      opName: '重置排班游标',
      run: async () => {
        await api.petResetSchedule(pet.uin);
        return '游标与轮次已归零';
      },
    },
    { label: '取消雇佣', opName: '取消雇佣', needOnline: true, run: async () => (await api.petCancelHire(pet.uin)).message },
    { label: '立刻领福袋', opName: '领福袋', needOnline: true, run: async () => (await api.petClaimCoinBags(pet.uin)).message },
    { label: '立刻领信箱', opName: '领信箱', needOnline: true, run: async () => (await api.petClaimMail(pet.uin)).message },
    {
      label: '刷新火花',
      opName: '刷新火花',
      needOnline: true,
      run: async () => `已拉取 ${(await api.petRefreshSparks(pet.uin)).length} 条火花`,
    },
    {
      label: '领每日广告福利',
      opName: '每日广告福利',
      needOnline: true,
      run: async () => (await api.petClaimAdGift(pet.uin)).message,
    },
  ];

  return (
    <>
      <section className="pt-5">
        <div className="aev-section-label px-1 pb-2">调度</div>
        <div className="rounded-[22px] px-4 py-3 text-[13px]" style={{ background: C.surface, border: `1px solid ${C.line}`, color: C.muted }}>
          <div>调度器：{pet.scheduler.running ? '运行中' : '已停'} · 并行 {pet.scheduler.accountsInFlight}</div>
          <div>长连接：{pet.online ? '在线' : '离线'} · {pet.dailyWindow || pet.windowStage || '无窗口'}</div>
          <div>下一轮：{pet.nextWakeAtMs > 0 ? clock(pet.nextWakeAtMs) : '—'} · 最近：{pet.scheduler.lastCycleDetail || 'idle'}</div>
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
            {quickOps.map((op) => (
              <button
                key={op.label}
                type="button"
                disabled={opsBusy || (op.needOnline && !pet.online)}
                className="aev-pill cursor-pointer disabled:opacity-45"
                style={{ background: C.sunken, color: op.accent ? C.accent : C.ink }}
                onClick={() => void runOp(op.opName, op.run)}
              >
                {op.label}
              </button>
            ))}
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
                <>
                  <button
                    type="button"
                    disabled={opsBusy || !pet.online}
                    className="aev-pill cursor-pointer disabled:opacity-45"
                    style={{ background: C.sunken, color: C.accent }}
                    onClick={() =>
                      void runOp('历史广告补领（打工）', async () => {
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
                      void runOp('历史广告补领（全部）', async () => {
                        const r = await api.petAdSweepStart(pet.uin, { kind: 'all' });
                        void adSweepQuery.refetch();
                        return r.message;
                      })
                    }
                  >
                    补领打工与冒险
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
    </>
  );
}
