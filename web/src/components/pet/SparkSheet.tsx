import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { RefreshCw } from 'lucide-react';
import { api, PetConfigDto, PetOverviewDto } from '../../api';
import { SegmentedControl } from '../ui/SegmentedControl';
import { FriendListSheet } from './FriendListSheet';
import { C, clock } from './petUtils';
import { PetSheet } from './PetPrimitives';
import { SettingNumberRow, SettingSwitchRow, SettingTimeRow } from './SettingsControls';

const CLEAR_DAYS = 7;

interface SparkRowModel {
  uin: string;
  nick: string;
  stage: 'LIT' | 'REKINDLE' | 'UNLIT' | string;
  days: number;
  gapDays: number;
  daysLeft: number;
  pokedToday: boolean;
  blocked: boolean;
  inList: boolean;
}

function rowBadge(r: SparkRowModel, listMode: string): string {
  if (r.blocked) return listMode === 'wl' ? '不在白名单' : '黑名单';
  if (r.stage === 'LIT') return `在燃 ${r.days}天`;
  if (r.stage === 'REKINDLE') return `待重燃 ${r.days}天`;
  return '未点亮';
}

function rowDetail(r: SparkRowModel, listMode: string): string {
  if (r.blocked) return listMode === 'wl' ? '不在白名单里，不踩' : '不踩、不回踩、不提醒';
  if (r.stage === 'REKINDLE') {
    return r.daysLeft >= 0 ? `再断 ${r.daysLeft} 天清零 · 今天互踩就能重燃` : '今天互踩就能重燃';
  }
  if (r.stage === 'LIT') return r.pokedToday ? '今天已踩' : '今天还没互踩';
  return r.pokedToday ? '今天已踩' : '连踩 3 天点亮';
}

function stageTint(r: SparkRowModel): string {
  if (r.blocked) return C.faint;
  if (r.stage === 'LIT') return C.work;
  if (r.stage === 'REKINDLE') return C.danger;
  return C.muted;
}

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
    () => new Set([...(pet.sparkPokedToday ?? []), ...roster.filter((s) => s.pokedToday).map((s) => s.uin)]),
    [pet.sparkPokedToday, roster],
  );
  const listMode: 'bl' | 'wl' = pet.config.sparkListMode === 'wl' ? 'wl' : 'bl';
  const listSet = useMemo(() => new Set(pet.config.sparkBlacklist ?? []), [pet.config.sparkBlacklist]);

  const [historyQuery, setHistoryQuery] = useState('');
  const [historyOnlyRisk, setHistoryOnlyRisk] = useState(false);

  const [showAll, setShowAll] = useState(false);
  const [allQuery, setAllQuery] = useState('');
  const [allChip, setAllChip] = useState<'lit' | 'rekindle' | 'unlit' | 'blocked' | null>(null);
  const [allSort, setAllSort] = useState<'days' | 'stage'>('days');
  const [listModal, setListModal] = useState(false);
  const [showSettings, setShowSettings] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [refreshingSparks, setRefreshingSparks] = useState(false);
  const sparkPokeCount = pet.counters?.spark_poke ?? 0;
  const sparkReturnCount = pet.counters?.spark_return ?? 0;
  const patTodayCount = (pet.patToday ?? []).length;
  const sparkBackoffActive = (pet.sparkBackoffUntilMs ?? 0) > Date.now();

  const friendsQuery = useQuery({
    queryKey: ['pet-friends', pet.uin],
    queryFn: () => api.petFriends(pet.uin),
    staleTime: 60_000,
    retry: false,
  });

  const refreshFriends = async () => {
    setRefreshing(true);
    try {
      await api.petFriends(pet.uin, true);
      await friendsQuery.refetch();
    } finally {
      setRefreshing(false);
    }
  };

  const rows = useMemo<SparkRowModel[]>(() => {
    const byUin = new Map(roster.map((s) => [s.uin, s]));
    const friendNicks = new Map((friendsQuery.data ?? []).map((f) => [f.uin, f.nick]));
    const uins = new Set<string>([
      ...roster.map((s) => s.uin),
      ...(friendsQuery.data ?? []).map((f) => f.uin),
    ]);
    return [...uins].map((uin) => {
      const s = byUin.get(uin);
      const stage = s?.stage ?? 'UNLIT';
      const gapDays = s?.gapDays ?? -1;
      const daysLeft = stage === 'REKINDLE' && gapDays >= 0 ? Math.max(0, CLEAR_DAYS - gapDays) : -1;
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
  }, [roster, friendsQuery.data, listMode, listSet, pokedSet]);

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
    const q = allQuery.trim().toLowerCase();
    const base = rows.filter((r) => {
      if (q && !r.nick.toLowerCase().includes(q) && !r.uin.includes(q)) return false;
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

  const [groupFilter, setGroupFilter] = useState('');
  const groups = useMemo(
    () => [...new Set((friendsQuery.data ?? []).map((f) => f.group).filter(Boolean))],
    [friendsQuery.data],
  );
  const groupFriends = useMemo(
    () => (friendsQuery.data ?? []).filter((f) => groupFilter !== '' && f.group === groupFilter),
    [friendsQuery.data, groupFilter],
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

  const historyRows = useMemo(() => {
    const q = historyQuery.trim().toLowerCase();
    return (pet.sparkFriendHistory ?? [])
      .filter((h) => (!historyOnlyRisk || h.atRisk) && (q === '' || h.nick.toLowerCase().includes(q) || h.uin.includes(q)))
      .reverse();
  }, [pet.sparkFriendHistory, historyOnlyRisk, historyQuery]);

  const renderRow = (r: SparkRowModel) => {
    const tint = stageTint(r);
    const toggleLabel = r.inList ? '移出' : listMode === 'wl' ? '加入' : '拉黑';
    return (
      <div key={r.uin} className="flex items-center gap-2.5 border-b px-3 py-2.5 last:border-b-0" style={{ borderColor: C.line }}>
        <div
          className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full text-[12px] font-semibold"
          style={{ background: `color-mix(in srgb, ${tint} 14%, transparent)`, color: tint }}
        >
          {r.nick.trim().slice(0, 1) || '?'}
        </div>
        <div className="min-w-0 flex-1">
          <div className="truncate text-[13px] font-medium">{r.nick}</div>
          <div className="truncate text-[12px]" style={{ color: C.muted }}>
            {rowDetail(r, listMode)}
          </div>
        </div>
        <span
          className="aev-pill shrink-0"
          style={{ background: `color-mix(in srgb, ${tint} 12%, transparent)`, color: tint }}
        >
          {rowBadge(r, listMode)}
        </span>
        {!r.blocked && !r.pokedToday && (
          <button
            type="button"
            className="shrink-0 rounded-full px-2.5 py-1 text-[12px] font-medium"
            style={{ background: C.sunken, color: C.ink }}
            onClick={() => onPoke(r.uin)}
          >
            补踩
          </button>
        )}
        <button
          type="button"
          className="shrink-0 rounded-full px-2 py-1 text-[12px]"
          style={{
            background: r.inList ? `color-mix(in srgb, ${C.accent} 12%, transparent)` : C.sunken,
            color: r.inList ? C.accent : C.muted,
          }}
          onClick={() => onToggleBlacklist(r.uin, !r.inList)}
        >
          {toggleLabel}
        </button>
      </div>
    );
  };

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
        <div className="mb-3 flex flex-wrap items-center gap-2 rounded-2xl px-3.5 py-2 text-[12px]" style={{ background: C.sunken, color: C.muted }}>
          <span>今日踩好友 <b className="aev-tnum" style={{ color: C.ink }}>{sparkPokeCount}</b></span>
          <span>· 回踩 <b className="aev-tnum" style={{ color: C.ink }}>{sparkReturnCount}</b></span>
          <span>· 摸好友 <b className="aev-tnum" style={{ color: C.ink }}>{patTodayCount}</b></span>
          {sparkBackoffActive && (
            <span style={{ color: C.warning }}>· 退避至 {clock(pet.sparkBackoffUntilMs!)}</span>
          )}
        </div>
      )}
      <div className="aev-scroll flex-1 overflow-y-auto px-5 pb-10">
        {/* 顶部三格摘要（对齐 Autoqqpet SparkScreen） */}
        <div className="mt-3 grid grid-cols-3 gap-2 rounded-[16px] px-4 py-3 text-center" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          <div>
            <div className="aev-tnum text-[18px] font-semibold" style={{ color: C.work }}>{litCount}</div>
            <div className="text-[12px]" style={{ color: C.muted }}>在燃</div>
          </div>
          <div>
            <div className="aev-tnum text-[18px] font-semibold" style={{ color: C.danger }}>{rekindleCount}</div>
            <div className="text-[12px]" style={{ color: C.muted }}>待重燃</div>
          </div>
          <div>
            <div className="aev-tnum text-[18px] font-semibold" style={{ color: C.accent }}>
              {targetRows.length > 0 ? `${pokedTargetCount}/${targetRows.length}` : '—'}
            </div>
            <div className="text-[12px]" style={{ color: C.muted }}>今日已踩</div>
          </div>
        </div>

        {/* 火花设置（对齐 Autoqqpet SparkScreen 内嵌设置卡） */}
        <div className="mt-3 rounded-[20px] px-4 py-3" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          <button
            type="button"
            onClick={() => setShowSettings((v) => !v)}
            className="flex w-full items-center justify-between text-left"
          >
            <div>
              <div className="text-[13px] font-medium">火花设置</div>
              <div className="mt-0.5 text-[12px]" style={{ color: C.muted }}>
                {pet.config.sparkEnabled
                  ? `每天自动踩 · 每轮 ${pet.config.sparkPerRound} 人 · ${pet.config.sparkMaxPerDay > 0 ? `每天 ${pet.config.sparkMaxPerDay} 人` : '不限日上限'}`
                  : '自动踩火花已关闭（仅手动补踩）'}
              </div>
            </div>
            <span className="text-[12px] font-medium" style={{ color: C.accent }}>
              {showSettings ? '收起' : '展开'}
            </span>
          </button>
          {showSettings && (
            <div className="mt-3 space-y-1 border-t pt-2" style={{ borderColor: C.line }}>
              <SettingSwitchRow
                label="每天自动踩好友"
                onHint="每天踩所有 QQ 宠物好友各一次，火花名单里排除的人除外（白名单模式只踩名单里的人）。"
                offHint="不自动踩好友。"
                checked={pet.config.sparkEnabled}
                onChange={(v) => onUpdateConfig({ sparkEnabled: v })}
              />
              {pet.config.sparkEnabled && (
                <>
                  <SettingSwitchRow
                    label="回踩访客"
                    onHint="非好友访客踩了你，就自动回踩一次，每人每天一次，火花名单排除的人不算。"
                    offHint="不回踩非好友访客。"
                    checked={pet.config.sparkReturnEnabled}
                    onChange={(v) => onUpdateConfig({ sparkReturnEnabled: v })}
                  />
                  <SettingNumberRow
                    label="每轮最多踩几人"
                    value={pet.config.sparkPerRound}
                    min={1}
                    max={50}
                    unit="人"
                    presets={[3, 5, 10]}
                    onChange={(v) => onUpdateConfig({ sparkPerRound: v })}
                  />
                  <SettingNumberRow
                    label="每天最多踩"
                    value={pet.config.sparkMaxPerDay}
                    min={0}
                    max={500}
                    unit="人"
                    unlimitedValue={0}
                    presets={[20, 50, 100]}
                    onChange={(v) => onUpdateConfig({ sparkMaxPerDay: v })}
                  />
                  <SettingSwitchRow
                    label="断火风险提醒"
                    onHint="连续 5 天以上未互踩时发出站内/系统提醒。"
                    offHint="关闭断火提醒。"
                    checked={pet.config.sparkRemindOn}
                    onChange={(v) => onUpdateConfig({ sparkRemindOn: v })}
                  />
                  <SettingSwitchRow
                    label="晚间未互踩提醒"
                    onHint="到了晚间提醒时间若仍有未互踩好友则推送提醒。"
                    offHint="不发晚间未互踩提醒。"
                    checked={pet.config.sparkTonightOn}
                    onChange={(v) => onUpdateConfig({ sparkTonightOn: v })}
                  />
                  {pet.config.sparkTonightOn && (
                    <SettingTimeRow
                      label="晚间提醒时间"
                      minutes={pet.config.sparkTonightAtMin ?? 1260}
                      onChange={(v) => onUpdateConfig({ sparkTonightAtMin: v })}
                    />
                  )}
                </>
              )}
            </div>
          )}
        </div>

        {/* 火花名单模式 + 弹窗批量管理（共用 FriendListSheet） */}
        <div className="mt-3 rounded-[20px] px-4 py-3" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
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

        {/* 需要关注（待重燃 + 今日未互踩的在燃好友） */}
        <div className="flex items-end justify-between px-1 pb-2 pt-5">
          <span className="aev-section-label">需要关注 · {attention.length}</span>
          <span className="text-[12px]" style={{ color: C.muted }}>
            {pet.sparkRosterAtMs > 0 ? `缓存于 ${clock(pet.sparkRosterAtMs)}` : '还没读过'}
          </span>
        </div>
        {rows.length === 0 ? (
          <div className="rounded-[16px] px-4 py-4 text-[12px]" style={{ background: C.sunken, color: C.muted }}>
            还没有好友与火花数据。托管跑起来后会自动读到；也可以点下方刷新。
          </div>
        ) : attention.length === 0 ? (
          <div className="rounded-[16px] px-4 py-3 text-[12px]" style={{ background: C.sunken, color: C.muted }}>
            没有待重燃的，在燃的今天都互踩过了。
          </div>
        ) : (
          <div className="rounded-[20px] py-1" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            {attention.map(renderRow)}
          </div>
        )}

        {/* 全部好友（默认收起，支持搜索/筛选/排序） */}
        {rows.length > 0 && (
          <div className="mt-3 rounded-[20px]" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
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
                <input
                  className="aev-input !py-1.5 text-[12px]"
                  placeholder="搜昵称或 QQ 号"
                  value={allQuery}
                  onChange={(e) => setAllQuery(e.target.value)}
                />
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
                          background: active ? `color-mix(in srgb, ${C.accent} 14%, transparent)` : C.sunken,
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
                  {filteredAll.map(renderRow)}
                </div>
              </div>
            )}
          </div>
        )}

        {/* 按分组批量 */}
        {groups.length > 0 && (
          <div className="mt-3 rounded-[20px] px-4 py-3" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            <div className="flex items-center gap-2">
              <span className="text-[13px] font-medium">按分组批量</span>
              <select className="aev-input !w-[140px] !py-1.5 !text-[14px]" value={groupFilter} onChange={(e) => setGroupFilter(e.target.value)}>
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
                  style={{ background: `color-mix(in srgb, ${C.danger} 12%, transparent)`, color: C.danger }}
                  onClick={() => onSetBlacklist([...listSet, ...groupFriends.map((f) => f.uin)])}
                >
                  {listMode === 'wl' ? '本组加入名单' : '本组拉黑'}
                </button>
                <button
                  type="button"
                  className="rounded-full px-2 py-1"
                  style={{ background: C.sunken, color: C.muted }}
                  onClick={() => onSetBlacklist([...listSet].filter((u) => !groupFriends.some((f) => f.uin === u)))}
                >
                  {listMode === 'wl' ? '本组移出名单' : '本组解除'}
                </button>
              </div>
            )}
          </div>
        )}

        {/* 最近 7 天与好友断火历史 */}
        {(pet.sparkHistory ?? []).length > 0 && (
          <div className="mt-3 rounded-[20px] px-4 py-2" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
            <div className="pb-1 text-[12px]" style={{ color: C.muted }}>
              最近 7 天
            </div>
            {(pet.sparkHistory ?? []).slice(-7).map((d) => (
              <div key={d.day} className="flex items-center gap-2 py-1 text-[12px]">
                <span className="aev-tnum w-[64px]" style={{ color: C.muted }}>
                  {d.day.slice(5)}
                </span>
                <span>
                  已踩 {d.poked}/{d.roster}
                </span>
                {d.atRisk > 0 && <span style={{ color: C.danger }}>断火 {d.atRisk}</span>}
              </div>
            ))}
          </div>
        )}

        <div className="mt-3 rounded-[20px] px-4 py-2" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          <div className="flex items-center justify-between pb-1">
            <span className="text-[12px]" style={{ color: C.danger }}>
              好友断火历史
            </span>
            <div className="flex items-center gap-2">
              <button
                type="button"
                className="rounded-full px-2 py-1 text-[12px]"
                style={{ background: C.sunken, color: C.ink }}
                disabled={historyRows.length === 0}
                onClick={() => {
                  const header = ['day', 'uin', 'nick', 'stage', 'days', 'gapDays', 'pokedToday', 'atRisk'];
                  const esc = (v: string | number | boolean) => `"${String(v).replace(/"/g, '""')}"`;
                  const lines = [
                    header.join(','),
                    ...historyRows.map((h) => [h.day, h.uin, h.nick, h.stage, h.days, h.gapDays, h.pokedToday, h.atRisk].map(esc).join(',')),
                  ];
                  const blob = new Blob(['\ufeff' + lines.join('\n')], { type: 'text/csv;charset=utf-8' });
                  const url = URL.createObjectURL(blob);
                  const a = document.createElement('a');
                  a.href = url;
                  a.download = `pet-spark-history-${pet.uin}.csv`;
                  a.click();
                  URL.revokeObjectURL(url);
                }}
              >
                导出 CSV
              </button>
              <label className="flex items-center gap-1 text-[12px]" style={{ color: C.muted }}>
                <input type="checkbox" checked={historyOnlyRisk} onChange={(e) => setHistoryOnlyRisk(e.target.checked)} />
                仅断火
              </label>
            </div>
          </div>
          <input
            className="aev-input mb-2 !py-1.5 text-[12px]"
            placeholder="搜昵称或 QQ 号"
            value={historyQuery}
            onChange={(e) => setHistoryQuery(e.target.value)}
          />
          {historyRows.map((h) => (
            <div key={`${h.day}-${h.uin}`} className="flex items-center gap-2 border-t py-1 text-[12px]" style={{ borderColor: C.line }}>
              <span className="aev-tnum w-[64px]" style={{ color: C.muted }}>
                {h.day.slice(5)}
              </span>
              <span className="min-w-0 flex-1 truncate">{h.nick || h.uin}</span>
              <span style={{ color: h.atRisk ? C.danger : C.muted }}>
                {h.atRisk ? (h.gapDays >= 0 ? `${h.gapDays} 天` : '待重燃') : h.pokedToday ? '已踩' : '未踩'}
              </span>
            </div>
          ))}
          {historyRows.length === 0 && (
            <div className="py-2 text-[12px]" style={{ color: C.muted }}>
              没有匹配的记录
            </div>
          )}
        </div>

        {/* 底部刷新与规则说明 */}
        <div className="mt-4">
          <button
            type="button"
            className="aev-btn aev-btn-secondary w-full"
            disabled={refreshing}
            onClick={refreshFriends}
          >
            {refreshing ? '正在刷新好友列表…' : '刷新好友与火花列表'}
          </button>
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
