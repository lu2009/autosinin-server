import { useMemo, useState } from 'react';
import { RefreshCw } from 'lucide-react';
import type { PetConfigDto, PetOverviewDto } from '../../api';
import { Button } from '../ui/Button';
import { SegmentedControl } from '../ui/SegmentedControl';
import { FriendListSheet } from './FriendListSheet';
import { FriendSearchInput, matchesFriendQuery, usePetFriends } from './FriendPrimitives';
import { C, clock } from './petUtils';
import { PetSheet } from './PetPrimitives';
import { SparkHistorySection } from './SparkHistorySection';
import { SparkRow, type SparkRowModel } from './SparkRow';
import { SparkSettingsCard } from './SparkSettingsCard';

const CLEAR_DAYS = 7;

export function SparkSheet({
  pet,
  onClose,
  onPoke,
  onToggleBlacklist,
  onSetBlacklist,
  onChangeListMode,
  onUpdateConfig,
  onPokeMany,
  onRefreshSparks,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  onPoke: (uin: string) => void;
  onToggleBlacklist: (uin: string, inList: boolean) => void;
  onSetBlacklist: (list: string[]) => void;
  onChangeListMode: (mode: 'bl' | 'wl') => void;
  onUpdateConfig: (patch: Partial<PetConfigDto>) => void;
  onOpenFriendCache?: () => void;
  onPokeMany: (uins: string[]) => void;
  onRefreshSparks?: () => Promise<void>;
}) {
  const roster = pet.sparkRoster ?? [];
  const pokedSet = useMemo(
    () =>
      new Set([
        ...(pet.sparkPokedToday ?? []),
        ...roster.filter((s) => s.pokedToday).map((s) => s.uin),
      ]),
    [pet.sparkPokedToday, roster],
  );
  const listMode: 'bl' | 'wl' = pet.config.sparkListMode === 'wl' ? 'wl' : 'bl';
  const listSet = useMemo(
    () => new Set(pet.config.sparkBlacklist ?? []),
    [pet.config.sparkBlacklist],
  );

  const [showAll, setShowAll] = useState(false);
  const [allQuery, setAllQuery] = useState('');
  const [allChip, setAllChip] = useState<'lit' | 'rekindle' | 'unlit' | 'blocked' | null>(null);
  const [allSort, setAllSort] = useState<'days' | 'stage'>('days');
  const [listModal, setListModal] = useState(false);
  const [refreshingSparks, setRefreshingSparks] = useState(false);
  const [groupFilter, setGroupFilter] = useState('');

  const sparkPokeCount = pet.counters?.spark_poke ?? 0;
  const sparkReturnCount = pet.counters?.spark_return ?? 0;
  const patTodayCount = (pet.patToday ?? []).length;
  const sparkBackoffActive = (pet.sparkBackoffUntilMs ?? 0) > Date.now();

  const { friends, refreshing, refreshFriends } = usePetFriends(pet.uin);

  const rows = useMemo<SparkRowModel[]>(() => {
    const byUin = new Map(roster.map((s) => [s.uin, s]));
    const friendNicks = new Map(friends.map((f) => [f.uin, f.nick]));
    const uins = new Set<string>([...roster.map((s) => s.uin), ...friends.map((f) => f.uin)]);
    return [...uins].map((uin) => {
      const s = byUin.get(uin);
      const stage = s?.stage ?? 'UNLIT';
      const gapDays = s?.gapDays ?? -1;
      const daysLeft =
        stage === 'REKINDLE' && gapDays >= 0 ? Math.max(0, CLEAR_DAYS - gapDays) : -1;
      const inList = listSet.has(uin);
      const blocked = listMode === 'wl' ? !inList : inList;
      return {
        uin,
        nick: (s?.nick && s.nick !== uin ? s.nick : friendNicks.get(uin)) || uin,
        stage,
        days: s?.days ?? 0,
        gapDays,
        daysLeft,
        pokedToday: pokedSet.has(uin) || s?.pokedToday === true,
        blocked,
        inList,
      };
    });
  }, [roster, friends, listMode, listSet, pokedSet]);

  const { litCount, rekindleCount, targetRows, pokedTargetCount } = useMemo(() => {
    let lit = 0;
    let rekindle = 0;
    let poked = 0;
    const targets: SparkRowModel[] = [];
    for (const r of rows) {
      if (r.blocked) continue;
      targets.push(r);
      if (r.stage === 'LIT') lit++;
      else if (r.stage === 'REKINDLE') rekindle++;
      if (r.pokedToday) poked++;
    }
    return { litCount: lit, rekindleCount: rekindle, targetRows: targets, pokedTargetCount: poked };
  }, [rows]);

  const attention = useMemo(() => {
    const rekindles = rows
      .filter((r) => !r.blocked && r.stage === 'REKINDLE')
      .sort((a, b) => {
        const al = a.daysLeft < 0 ? 99 : a.daysLeft;
        const bl = b.daysLeft < 0 ? 99 : b.daysLeft;
        return al !== bl ? al - bl : b.days - a.days;
      });
    const unpokedLit = rows
      .filter((r) => !r.blocked && r.stage === 'LIT' && !r.pokedToday)
      .sort((a, b) => b.days - a.days);
    return [...rekindles, ...unpokedLit];
  }, [rows]);

  const filteredAll = useMemo(() => {
    const base = rows.filter((r) => {
      if (!matchesFriendQuery(r.nick, r.uin, allQuery)) return false;
      if (allChip === 'lit') return r.stage === 'LIT' && !r.blocked;
      if (allChip === 'rekindle') return r.stage === 'REKINDLE' && !r.blocked;
      if (allChip === 'unlit') return (r.stage === 'UNLIT' || r.stage === 'UNKNOWN') && !r.blocked;
      if (allChip === 'blocked') return r.blocked;
      return true;
    });
    if (allSort === 'stage') {
      const rank = (s: string) => (s === 'REKINDLE' ? 0 : s === 'LIT' ? 1 : 2);
      return [...base].sort((a, b) => rank(a.stage) - rank(b.stage) || b.days - a.days);
    }
    return [...base].sort((a, b) => b.days - a.days || a.nick.localeCompare(b.nick));
  }, [rows, allQuery, allChip, allSort]);

  const groups = useMemo(() => [...new Set(friends.map((f) => f.group).filter(Boolean))], [friends]);
  const groupFriends = useMemo(
    () => friends.filter((f) => groupFilter !== '' && f.group === groupFilter),
    [friends, groupFilter],
  );
  const groupPokeTargets = useMemo(
    () =>
      groupFriends
        .filter((f) => {
          const inList = listSet.has(f.uin);
          const blocked = listMode === 'wl' ? !inList : inList;
          return !blocked && !pokedSet.has(f.uin);
        })
        .map((f) => f.uin),
    [groupFriends, listSet, listMode, pokedSet],
  );

  const handleRefreshSparks = async () => {
    if (!onRefreshSparks || refreshingSparks) return;
    setRefreshingSparks(true);
    try {
      await onRefreshSparks();
    } finally {
      setRefreshingSparks(false);
    }
  };

  return (
    <>
      <PetSheet
        title="火花"
        subtitle="和好友连续互踩的天数。名单可切换黑/白模式。"
        onClose={onClose}
        headerActions={
          onRefreshSparks ? (
            <button
              type="button"
              disabled={refreshingSparks}
              onClick={() => void handleRefreshSparks()}
              className="inline-flex items-center gap-1 rounded-full bg-[var(--bg-sunken)] px-2.5 py-1 text-[12px] font-medium text-[var(--label-primary)] transition-colors hover:text-[var(--tint-blue)] disabled:opacity-50"
              title="立即向服务器拉取最新火花名单"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${refreshingSparks ? 'animate-spin' : ''}`} />
              {refreshingSparks ? '刷新中' : '刷新火花'}
            </button>
          ) : undefined
        }
      >
        {(sparkPokeCount > 0 || sparkReturnCount > 0 || patTodayCount > 0 || sparkBackoffActive) && (
          <div
            className="mb-3 flex flex-wrap items-center gap-2 rounded-2xl px-3.5 py-2 text-[12px]"
            style={{ background: C.sunken, color: C.muted }}
          >
            <span>
              今日踩好友 <b className="tabular-nums" style={{ color: C.ink }}>{sparkPokeCount}</b>
            </span>
            <span>
              · 回踩 <b className="tabular-nums" style={{ color: C.ink }}>{sparkReturnCount}</b>
            </span>
            <span>
              · 摸好友 <b className="tabular-nums" style={{ color: C.ink }}>{patTodayCount}</b>
            </span>
            {sparkBackoffActive && (
              <span style={{ color: C.warning }}>· 退避至 {clock(pet.sparkBackoffUntilMs!)}</span>
            )}
          </div>
        )}

        <div className="ui-scroll flex-1 overflow-y-auto px-5 pb-10">
          {/* 顶部三格摘要 */}
          <div
            className="mt-3 grid grid-cols-3 gap-2 rounded-[16px] px-4 py-3 text-center"
            style={{ background: C.surface, border: `1px solid ${C.line}` }}
          >
            <div>
              <div className="tabular-nums text-[18px] font-semibold" style={{ color: C.work }}>
                {litCount}
              </div>
              <div className="text-[12px]" style={{ color: C.muted }}>在燃</div>
            </div>
            <div>
              <div className="tabular-nums text-[18px] font-semibold" style={{ color: C.danger }}>
                {rekindleCount}
              </div>
              <div className="text-[12px]" style={{ color: C.muted }}>待重燃</div>
            </div>
            <div>
              <div className="tabular-nums text-[18px] font-semibold" style={{ color: C.accent }}>
                {targetRows.length > 0 ? `${pokedTargetCount}/${targetRows.length}` : '—'}
              </div>
              <div className="text-[12px]" style={{ color: C.muted }}>今日已踩</div>
            </div>
          </div>

          <SparkSettingsCard config={pet.config} onUpdateConfig={onUpdateConfig} />

          {/* 火花名单模式 + 弹窗批量管理 */}
          <div
            className="mt-3 rounded-[20px] px-4 py-3"
            style={{ background: C.surface, border: `1px solid ${C.line}` }}
          >
            <div className="flex items-center justify-between gap-2">
              <div>
                <div className="text-[13px] font-medium">火花名单（{listSet.size} 人）</div>
                <div className="mt-0.5 text-[12px]" style={{ color: C.muted }}>
                  {listMode === 'wl'
                    ? '白名单模式：只踩名单里的人（名单为空 = 踩所有）'
                    : '黑名单模式：名单里的人永不踩、不回踩、不提醒'}
                </div>
              </div>
              <button
                type="button"
                className="shrink-0 rounded-full px-2.5 py-1 text-[12px]"
                style={{ background: C.sunken, color: C.accent }}
                onClick={() => setListModal(true)}
              >
                管理名单
              </button>
            </div>
            <div className="mt-2.5">
              <SegmentedControl
                fullWidth
                value={listMode}
                onChange={(next) => onChangeListMode(next as 'bl' | 'wl')}
                options={[
                  { value: 'bl', label: '黑名单' },
                  { value: 'wl', label: '白名单' },
                ]}
              />
            </div>
          </div>

          {/* 需要关注 */}
          <div className="flex items-end justify-between px-1 pb-2 pt-5">
            <span className="ui-section-label">需要关注 · {attention.length}</span>
            <span className="text-[12px]" style={{ color: C.muted }}>
              {pet.sparkRosterAtMs > 0 ? `缓存于 ${clock(pet.sparkRosterAtMs)}` : '还没读过'}
            </span>
          </div>
          {rows.length === 0 ? (
            <div
              className="rounded-[16px] px-4 py-4 text-[12px]"
              style={{ background: C.sunken, color: C.muted }}
            >
              还没有好友与火花数据。托管跑起来后会自动读到；也可以点下方刷新。
            </div>
          ) : attention.length === 0 ? (
            <div
              className="rounded-[16px] px-4 py-3 text-[12px]"
              style={{ background: C.sunken, color: C.muted }}
            >
              没有待重燃的，在燃的今天都互踩过了。
            </div>
          ) : (
            <div
              className="rounded-[20px] py-1"
              style={{ background: C.surface, border: `1px solid ${C.line}` }}
            >
              {attention.map((r) => (
                <SparkRow
                  key={r.uin}
                  row={r}
                  listMode={listMode}
                  onPoke={onPoke}
                  onToggleBlacklist={onToggleBlacklist}
                />
              ))}
            </div>
          )}

          {/* 全部好友 */}
          {rows.length > 0 && (
            <div
              className="mt-3 rounded-[20px]"
              style={{ background: C.surface, border: `1px solid ${C.line}` }}
            >
              <button
                type="button"
                onClick={() => setShowAll((v) => !v)}
                className="flex w-full items-center justify-between px-4 py-3 text-left"
              >
                <span className="text-[13px] font-medium">全部好友（{rows.length}）</span>
                <span className="text-[12px] font-medium" style={{ color: C.accent }}>
                  {showAll ? '收起' : '展开'}
                </span>
              </button>
              {showAll && (
                <div className="border-t px-3 pb-2 pt-3" style={{ borderColor: C.line }}>
                  <FriendSearchInput value={allQuery} onChange={setAllQuery} compact />
                  <div className="mt-2 flex flex-wrap gap-1.5">
                    {(
                      [
                        ['lit', '在燃'],
                        ['rekindle', '待重燃'],
                        ['unlit', '未点亮'],
                        ['blocked', '不踩'],
                      ] as const
                    ).map(([k, label]) => {
                      const active = allChip === k;
                      return (
                        <button
                          key={k}
                          type="button"
                          onClick={() => setAllChip(active ? null : k)}
                          className="rounded-full px-3 py-1 text-[12px] font-medium"
                          style={{
                            background: active
                              ? `color-mix(in srgb, ${C.accent} 14%, transparent)`
                              : C.sunken,
                            color: active ? C.accent : C.ink,
                          }}
                        >
                          {label}
                        </button>
                      );
                    })}
                  </div>
                  <div className="mt-2">
                    <SegmentedControl
                      fullWidth
                      value={allSort}
                      onChange={(next) => setAllSort(next as 'days' | 'stage')}
                      options={[
                        { value: 'days', label: '按天数' },
                        { value: 'stage', label: '按阶段' },
                      ]}
                    />
                  </div>
                  <div className="px-1 py-2 text-[12px]" style={{ color: C.muted }}>
                    {filteredAll.length} 人
                  </div>
                  <div className="rounded-[14px]" style={{ border: `1px solid ${C.line}` }}>
                    {filteredAll.map((r) => (
                      <SparkRow
                        key={r.uin}
                        row={r}
                        listMode={listMode}
                        onPoke={onPoke}
                        onToggleBlacklist={onToggleBlacklist}
                      />
                    ))}
                  </div>
                </div>
              )}
            </div>
          )}

          {/* 按分组批量 */}
          {groups.length > 0 && (
            <div
              className="mt-3 rounded-[20px] px-4 py-3"
              style={{ background: C.surface, border: `1px solid ${C.line}` }}
            >
              <div className="flex items-center gap-2">
                <span className="text-[13px] font-medium">按分组批量</span>
                <select
                  aria-label="按分组批量"
                  className="ui-input !w-[140px] !py-1.5 !text-[14px]"
                  value={groupFilter}
                  onChange={(e) => setGroupFilter(e.target.value)}
                >
                  <option value="">选择分组</option>
                  {groups.map((g) => (
                    <option key={g} value={g}>
                      {g}
                    </option>
                  ))}
                </select>
              </div>
              {groupFilter !== '' && (
                <div className="mt-2 flex flex-wrap items-center gap-2 text-[12px]">
                  <span style={{ color: C.muted }}>{groupFriends.length} 人</span>
                  <button
                    type="button"
                    className="rounded-full px-2 py-1"
                    style={{ background: C.sunken, color: C.ink }}
                    onClick={() => onPokeMany(groupPokeTargets)}
                    disabled={groupPokeTargets.length === 0}
                  >
                    本组补踩
                  </button>
                  <button
                    type="button"
                    className="rounded-full px-2 py-1"
                    style={{
                      background: `color-mix(in srgb, ${C.danger} 12%, transparent)`,
                      color: C.danger,
                    }}
                    onClick={() => onSetBlacklist([...listSet, ...groupFriends.map((f) => f.uin)])}
                  >
                    {listMode === 'wl' ? '本组加入名单' : '本组拉黑'}
                  </button>
                  <button
                    type="button"
                    className="rounded-full px-2 py-1"
                    style={{ background: C.sunken, color: C.muted }}
                    onClick={() =>
                      onSetBlacklist(
                        [...listSet].filter((u) => !groupFriends.some((f) => f.uin === u)),
                      )
                    }
                  >
                    {listMode === 'wl' ? '本组移出名单' : '本组解除'}
                  </button>
                </div>
              )}
            </div>
          )}

          <SparkHistorySection
            uin={pet.uin}
            sparkHistory={pet.sparkHistory ?? []}
            sparkFriendHistory={pet.sparkFriendHistory ?? []}
          />

          {/* 底部刷新与规则说明 */}
          <div className="mt-4">
            <Button
              variant="secondary"
              size="md"
              loading={refreshing}
              onClick={refreshFriends}
              className="w-full"
            >
              {refreshing ? '正在刷新好友列表…' : '刷新好友与火花列表'}
            </Button>
            <p className="mt-2 px-1 text-[12px]" style={{ color: C.muted }}>
              连踩 3 天点亮；漏一天进入「待重燃」，天数保留；连续 7 天不互踩才清零。
            </p>
          </div>
        </div>
      </PetSheet>
      {listModal && (
        <FriendListSheet
          pet={pet}
          which="spark"
          initialMode={listMode}
          initialList={pet.config.sparkBlacklist ?? []}
          onClose={() => setListModal(false)}
          onSave={(list, mode) => onUpdateConfig({ sparkBlacklist: list, sparkListMode: mode })}
        />
      )}
    </>
  );
}
