import { useState } from 'react';
import { Swords } from 'lucide-react';
import { PetConfigDto, PetOverviewDto } from '../../api';
import { Button } from '../ui/Button';
import { C, clock, friendlyError } from './petUtils';
import { PetSheet } from './PetPrimitives';
import { SettingNumberRow, SettingSwitchRow } from './SettingsControls';

export function PkSheet({
  pet,
  onClose,
  onUpdateConfig,
  onPkNow,
  pkPending,
  onUnblock,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  onUpdateConfig: (patch: Partial<PetConfigDto>) => void;
  onPkNow: () => Promise<void>;
  pkPending: boolean;
  onUnblock: (uin?: string) => void;
}) {
  const [pkError, setPkError] = useState('');
  const cfg = pet.config;
  const ownPower = pet.strength + pet.intel + pet.charm;
  const maxEnemyPower = ownPower > 0 ? Math.floor((ownPower * cfg.pkMarginPct) / 100) : 0;
  const pkDone = pet.report?.pk ?? 0;
  const pkHistory = (pet.pkHistory ?? []).slice(-10).reverse();
  const excluded = pet.pkExcludedUins ?? [];

  return (
    <PetSheet title="PK" subtitle="战绩 · 策略门槛 · 黑名单 · 对战记录" onClose={onClose}>
      <div className="ui-scroll flex-1 overflow-y-auto px-5 pb-10 pt-4">
        {/* 顶部战绩与立即开打卡 */}
        <div
          className="rounded-[20px] px-4 py-3.5"
          style={{ background: C.surface, border: `1px solid ${C.line}` }}
        >
          <div className="flex items-start justify-between gap-3">
            <div>
              <div className="text-[12px]" style={{ color: C.muted }}>
                今日胜率 · 已打 {pkDone}/{cfg.pkMaxPerDay} 场
              </div>
              <div className="tabular-nums mt-0.5 text-[26px] font-semibold leading-tight">
                {pet.report?.pkWinRate ?? 0}%
              </div>
              <div className="tabular-nums mt-1 text-[12px]" style={{ color: C.muted }}>
                {pet.report?.pkWin ?? 0} 胜 / {pet.report?.pkLoss ?? 0} 负
                {ownPower > 0 && ` · 我方战力 ${ownPower}（挑 ≤${maxEnemyPower}）`}
              </div>
            </div>

            <Button
              variant="primary"
              size="sm"
              loading={pkPending}
              disabled={!pet.online}
              icon={<Swords className="h-3.5 w-3.5" />}
              onClick={async () => {
                setPkError('');
                try {
                  await onPkNow();
                } catch (e) {
                  setPkError(friendlyError(e instanceof Error ? e.message : String(e)));
                }
              }}
            >
              {pkPending ? 'PK 中…' : '打一场 PK'}
            </Button>
          </div>

          {cfg.pkMaxPerDay > 0 && (
            <div className="mt-3 h-1.5 w-full overflow-hidden rounded-full" style={{ background: C.sunken }}>
              <div
                className="h-full rounded-full transition-all"
                style={{
                  width: `${Math.min(100, Math.round((pkDone / Math.max(1, cfg.pkMaxPerDay)) * 100))}%`,
                  background: C.accent,
                }}
              />
            </div>
          )}

          {pkError && (
            <div
              className="mt-2.5 rounded-xl px-3 py-2 text-[12px]"
              style={{ background: `color-mix(in srgb, ${C.danger} 10%, transparent)`, color: C.danger }}
            >
              {pkError}
            </div>
          )}
        </div>

        {/* PK 策略配置（即时生效） */}
        <section className="pt-5">
          <div className="ui-section-label px-1 pb-2">策略配置</div>
          <div className="ui-surface divide-y divide-[var(--line-subtle)] overflow-hidden">
            <SettingSwitchRow
              label="任务中顺带 PK"
              onHint="主任务进行时顺手挑比自己弱的好友 PK。"
              offHint="不自动 PK，仅支持上方手动开打。"
              checked={cfg.pkEnabled}
              onChange={(v) => onUpdateConfig({ pkEnabled: v })}
            />
            {cfg.pkEnabled && (
              <>
                <SettingSwitchRow
                  label="PK 输了拉黑对方"
                  onHint="PK 输了就把对方排除出互动，之后不再和他 PK（可在下方解除）。"
                  offHint="PK 输了也不处理，还能再和他打。"
                  checked={cfg.pkBlacklistOnLoss}
                  onChange={(v) => onUpdateConfig({ pkBlacklistOnLoss: v })}
                />
                <SettingNumberRow
                  label="每天最多 PK"
                  value={cfg.pkMaxPerDay}
                  min={1}
                  max={50}
                  unit="场"
                  presets={[3, 5, 10]}
                  onChange={(v) => onUpdateConfig({ pkMaxPerDay: v })}
                />
                <SettingNumberRow
                  label="单轮触发概率"
                  value={cfg.pkChancePercent}
                  min={1}
                  max={100}
                  unit="%"
                  presets={[15, 30, 50, 100]}
                  onChange={(v) => onUpdateConfig({ pkChancePercent: v })}
                />
                <SettingNumberRow
                  label="只挑多弱的对手"
                  hint={
                    ownPower > 0
                      ? `对手战力不超过我的该百分比（当前挑 ≤${maxEnemyPower}）`
                      : '对手战力不超过我的该百分比（默认 85%）'
                  }
                  value={cfg.pkMarginPct}
                  min={10}
                  max={200}
                  unit="%"
                  presets={[70, 85, 95]}
                  onChange={(v) => onUpdateConfig({ pkMarginPct: v })}
                />
              </>
            )}
          </div>
        </section>

        {/* 黑名单 */}
        {excluded.length > 0 && (
          <section className="pt-5">
            <div className="flex items-center justify-between px-1 pb-2">
              <div className="ui-section-label">已拉黑对手 · {excluded.length}</div>
              <button
                type="button"
                className="text-[12px] font-medium"
                style={{ color: C.accent }}
                onClick={() => onUnblock()}
              >
                清空名单
              </button>
            </div>
            <div
              className="rounded-[18px] px-3.5 py-3"
              style={{ background: C.surface, border: `1px solid ${C.line}` }}
            >
              <div className="flex flex-wrap gap-1.5">
                {excluded.map((u) => {
                  const nick = (pet.pkHistory ?? []).find((h) => h.uin === u)?.name;
                  return (
                    <button
                      key={u}
                      type="button"
                      className="ui-pill"
                      style={{ background: C.sunken, color: C.ink }}
                      onClick={() => onUnblock(u)}
                    >
                      {nick ? `${nick} (${u})` : u} · 解除
                    </button>
                  );
                })}
              </div>
            </div>
          </section>
        )}

        {/* 对战记录 */}
        <section className="pt-5">
          <div className="ui-section-label px-1 pb-2">近期对战</div>
          <div
            className="rounded-[18px] px-4 py-1.5"
            style={{ background: C.surface, border: `1px solid ${C.line}` }}
          >
            {pkHistory.length === 0 ? (
              <div className="py-4 text-center text-[12.5px]" style={{ color: C.muted }}>
                还没有 PK 记录
              </div>
            ) : (
              pkHistory.map((r) => {
                const rewardText = Object.entries(r.rewards ?? {})
                  .filter(([, v]) => v !== 0)
                  .map(([k, v]) => `${k}${v > 0 ? `+${v}` : v}`)
                  .join(' ');
                return (
                  <div
                    key={`${r.uin}-${r.atMs}`}
                    className="flex items-center gap-2 border-b py-2.5 text-[12px] last:border-b-0"
                    style={{ borderColor: C.line }}
                  >
                    <span
                      className="ui-pill shrink-0 !py-0.5 text-[12px]"
                      style={{
                        background: r.won
                          ? `color-mix(in srgb, ${C.success} 14%, transparent)`
                          : `color-mix(in srgb, ${C.danger} 14%, transparent)`,
                        color: r.won ? C.success : C.danger,
                      }}
                    >
                      {r.won == null ? '?' : r.won ? '胜' : '负'}
                    </span>
                    <div className="min-w-0 flex-1">
                      <div className="truncate font-medium">{r.name || r.uin}</div>
                      {(r.title || rewardText) && (
                        <div className="truncate text-[12px]" style={{ color: C.muted }}>
                          {[r.title, rewardText].filter(Boolean).join(' · ')}
                        </div>
                      )}
                    </div>
                    <span className="tabular-nums shrink-0" style={{ color: C.muted }}>
                      {r.power}
                    </span>
                    <span className="tabular-nums shrink-0" style={{ color: C.faint }}>
                      {clock(r.atMs)}
                    </span>
                  </div>
                );
              })
            )}
          </div>
        </section>
      </div>
    </PetSheet>
  );
}
