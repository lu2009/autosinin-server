import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { api, PetOverviewDto } from '../../api';
import { C, clock } from './petUtils';
import { PetSheet } from './PetPrimitives';

export function SparkSheet({
  pet,
  onClose,
  onPoke,
  onToggleBlacklist,
  onSetBlacklist,
  onOpenFriendCache,
  onPokeMany,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  onPoke: (uin: string) => void;
  onToggleBlacklist: (uin: string, blocked: boolean) => void;
  onSetBlacklist: (list: string[]) => void;
  onOpenFriendCache: () => void;
  onPokeMany: (uins: string[]) => void;
}) {
  const roster = pet.sparkRoster ?? [];
  const urgent = roster.filter((s) => s.stage === 'REKINDLE' && s.gapDays >= 5);
  const tonight = roster.filter((s) => s.stage === 'LIT' && !s.pokedToday);
  const pokedToday = new Set([...(pet.sparkPokedToday ?? []), ...roster.filter((s) => s.pokedToday).map((s) => s.uin)]);
  const blacklist = new Set(pet.config.sparkBlacklist ?? []);
  const sparkWhite = pet.config.sparkListMode === 'wl';
  const [blacklistText, setBlacklistText] = useState((pet.config.sparkBlacklist ?? []).join('\n'));
  const [blacklistMsg, setBlacklistMsg] = useState('');
  const [historyQuery, setHistoryQuery] = useState('');
  const [historyOnlyRisk, setHistoryOnlyRisk] = useState(false);

  useEffect(() => {
    setBlacklistText((pet.config.sparkBlacklist ?? []).join('\n'));
  }, [pet.config.sparkBlacklist?.join(',')]);

  const friendsQuery = useQuery({
    queryKey: ['pet-friends', pet.uin],
    queryFn: () => api.petFriends(pet.uin),
    staleTime: 60_000,
    retry: false,
  });

  const refreshFriends = async () => {
    await api.petFriends(pet.uin, true);
    await friendsQuery.refetch();
  };

  const nicknamePool = useMemo(() => {
    const map = new Map<string, { uin: string; nick: string }>();
    for (const f of friendsQuery.data ?? []) map.set(f.uin, { uin: f.uin, nick: f.nick });
    for (const s of roster) map.set(s.uin, { uin: s.uin, nick: s.nick });
    return [...map.values()];
  }, [friendsQuery.data, roster]);

  const groups = [...new Set((friendsQuery.data ?? []).map((f) => f.group).filter(Boolean))];
  const [groupFilter, setGroupFilter] = useState('');
  const groupFriends = (friendsQuery.data ?? []).filter((f) => groupFilter !== '' && f.group === groupFilter);
  const groupPokeTargets = groupFriends.filter((f) => !blacklist.has(f.uin) && !pokedToday.has(f.uin)).map((f) => f.uin);

  const historyRows = (pet.sparkFriendHistory ?? [])
    .filter((h) => !historyOnlyRisk || h.atRisk)
    .filter((h) => {
      const q = historyQuery.trim().toLowerCase();
      return q === '' || h.nick.toLowerCase().includes(q) || h.uin.includes(q);
    })
    .reverse();

  return (
    <PetSheet title="火花" subtitle={`名册 ${roster.length} 人 · 今日已踩 ${pokedToday.size}`} onClose={onClose}>
      <div className="aev-scroll flex-1 overflow-y-auto px-5 pb-10">
        {urgent.length > 0 && (
          <div className="mt-3 rounded-[20px] px-4 py-3 text-[13px]" style={{ background: `color-mix(in srgb, ${C.danger} 10%, transparent)`, color: C.danger }}>
            快断了：{urgent.slice(0, 3).map((s) => `${s.nick || s.uin}(${s.gapDays}天)`).join('、')}
          </div>
        )}
        {tonight.length > 0 && (
          <div className="mt-2 rounded-[20px] px-4 py-3 text-[13px]" style={{ background: C.surface, border: `1px solid ${C.line}`, color: C.ink }}>
            今晚还没互踩：{tonight.slice(0, 3).map((s) => s.nick || s.uin).join('、')}
            {tonight.length > 3 ? ` 等 ${tonight.length} 人` : ''}
          </div>
        )}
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

        <div className="mt-3 rounded-[20px] px-4 py-3" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          <div className="flex items-center justify-between">
            <span className="text-[13px] font-medium">{sparkWhite ? '批量白名单' : '批量黑名单'}</span>
            <button
              type="button"
              className="rounded-full px-2 py-1 text-[12px]"
              style={{ background: C.sunken, color: C.ink }}
              onClick={onOpenFriendCache}
            >
              好友备注/分组
            </button>
            <button
              type="button"
              className="rounded-full px-2 py-1 text-[12px]"
              style={{ background: C.sunken, color: C.ink }}
              onClick={refreshFriends}
            >
              刷新好友池
            </button>
            <span className="text-[12px]" style={{ color: C.muted }}>
              {blacklist.size} 人
            </span>
          </div>
          <textarea
            className="aev-input mt-2 min-h-[72px] w-full resize-y"
            placeholder="每行一个 QQ 号或昵称，也可用空格/逗号分隔"
            value={blacklistText}
            onChange={(e) => setBlacklistText(e.target.value)}
          />
          <div className="mt-1 text-[12px]" style={{ color: blacklistMsg.startsWith('已匹配') && !blacklistMsg.includes('未找到') ? C.success : C.muted }}>
            {blacklistMsg || `昵称按好友池（${nicknamePool.length} 人）匹配；缓存于 ${pet.friendRosterAtMs > 0 ? clock(pet.friendRosterAtMs) : '尚未缓存'}。`}
          </div>
          <div className="mt-2 flex items-center gap-2">
            <button
              type="button"
              className="aev-btn aev-btn-secondary"
              onClick={() => {
                const tokens = blacklistText
                  .split(/[\s,，;]+/)
                  .map((x) => x.trim())
                  .filter(Boolean);
                const resolved: string[] = [];
                const missing: string[] = [];
                for (const token of tokens) {
                  if (/^\d+$/.test(token)) {
                    resolved.push(token);
                    continue;
                  }
                  const hits = nicknamePool.filter((s) => s.nick === token || s.nick.includes(token));
                  if (hits.length === 0) missing.push(token);
                  else hits.forEach((s) => resolved.push(s.uin));
                }
                const merged = [...new Set(resolved)];
                onSetBlacklist(merged);
                setBlacklistText(merged.join('\n'));
                setBlacklistMsg(
                  `已匹配 ${merged.length} 人` + (missing.length > 0 ? `；未找到昵称：${missing.slice(0, 5).join('、')}` : ''),
                );
              }}
            >
              {sparkWhite ? '保存白名单' : '保存黑名单'}
            </button>
            <button
              type="button"
              className="text-[12px]"
              style={{ color: C.muted }}
              onClick={() => {
                setBlacklistText('');
                onSetBlacklist([]);
              }}
            >
              清空名单
            </button>
          </div>
        </div>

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
                  onClick={() => onSetBlacklist([...blacklist, ...groupFriends.map((f) => f.uin)])}
                >
                  {sparkWhite ? '本组加入名单' : '本组拉黑'}
                </button>
                <button
                  type="button"
                  className="rounded-full px-2 py-1"
                  style={{ background: C.sunken, color: C.muted }}
                  onClick={() => onSetBlacklist([...blacklist].filter((u) => !groupFriends.some((f) => f.uin === u)))}
                >
                  {sparkWhite ? '本组移出名单' : '本组解除'}
                </button>
              </div>
            )}
          </div>
        )}

        <div className="mt-3 rounded-[22px] py-1" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          {roster.map((s) => (
            <div key={s.uin} className="flex items-center gap-2 border-b px-3 py-2.5 last:border-b-0" style={{ borderColor: C.line }}>
              <span className="aev-pill" style={{ background: C.sunken, color: s.stage === 'LIT' ? C.accent : s.stage === 'REKINDLE' ? C.danger : C.muted }}>
                {s.stage === 'LIT' ? '亮' : s.stage === 'REKINDLE' ? '待燃' : s.stage === 'UNLIT' ? '未点亮' : '?'}
              </span>
              <div className="min-w-0 flex-1">
                <div className="truncate text-[13px] font-medium">{s.nick || s.uin}</div>
                <div className="text-[12px]" style={{ color: C.muted }}>
                  连 {s.days} 天{s.gapDays >= 0 ? ` · ${s.gapDays} 天没互踩` : ''}
                  {s.pokedToday ? ' · 今日已踩' : ''}
                </div>
              </div>
              {blacklist.has(s.uin) ? (
                <button
                  type="button"
                  className="rounded-full px-2.5 py-1 text-[12px]"
                  style={{ background: `color-mix(in srgb, ${C.danger} 12%, transparent)`, color: C.danger }}
                  onClick={() => onToggleBlacklist(s.uin, false)}
                >
                  {sparkWhite ? '移出名单' : '解除拉黑'}
                </button>
              ) : s.pokedToday ? (
                <span className="text-[12px]" style={{ color: C.success }}>
                  已踩
                </span>
              ) : (
                <button
                  type="button"
                  className="rounded-full px-2.5 py-1 text-[12px]"
                  style={{ background: C.sunken, color: C.ink }}
                  onClick={() => onPoke(s.uin)}
                >
                  补踩
                </button>
              )}
              {!blacklist.has(s.uin) && (
                <button
                  type="button"
                  className="rounded-full px-2 py-1 text-[12px]"
                  style={{ background: C.sunken, color: C.muted }}
                  onClick={() => onToggleBlacklist(s.uin, true)}
                >
                  拉黑
                </button>
              )}
            </div>
          ))}
          {roster.length === 0 && (
            <div className="px-3 py-5 text-[13px]" style={{ color: C.muted }}>
              还没有火花名册。先跑一轮巡检。
            </div>
          )}
        </div>
        <div className="pt-3 text-[12px]" style={{ color: C.faint }}>
          名册缓存于 {pet.sparkRosterAtMs > 0 ? clock(pet.sparkRosterAtMs) : '—'}；断火提醒按 gapDays ≥5 与今晚 20:00 后判断。
        </div>
      </div>
    </PetSheet>
  );
}
