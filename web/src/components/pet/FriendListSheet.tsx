import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { RefreshCw, Search, X } from 'lucide-react';
import { api, PetOverviewDto } from '../../api';
import { Button } from '../ui/Button';
import { SegmentedControl } from '../ui/SegmentedControl';
import { PetSheet } from './PetPrimitives';
import { C } from './petUtils';

export type FriendListKind = 'hire' | 'friend' | 'spark';

export function FriendListSheet({
  pet,
  which,
  initialMode,
  initialList,
  onClose,
  onSave,
}: {
  pet: PetOverviewDto;
  which: FriendListKind;
  initialMode: 'wl' | 'bl';
  initialList: string[];
  onClose: () => void;
  onSave: (list: string[], mode: 'wl' | 'bl') => void;
}) {
  const [mode, setMode] = useState<'wl' | 'bl'>(initialMode);
  const [chosen, setChosen] = useState<Set<string>>(() => new Set(initialList));
  const [query, setQuery] = useState('');
  const [showManual, setShowManual] = useState(false);
  const [manualText, setManualText] = useState('');
  const [refreshing, setRefreshing] = useState(false);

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

  const pool = useMemo(() => {
    const byUin = new Map<string, { uin: string; nick: string }>();
    for (const f of friendsQuery.data ?? []) {
      if (f.uin) byUin.set(f.uin, { uin: f.uin, nick: f.nick || f.uin });
    }
    for (const s of pet.sparkRoster ?? []) {
      if (s.uin && !byUin.has(s.uin)) {
        byUin.set(s.uin, { uin: s.uin, nick: s.nick || s.uin });
      }
    }
    for (const uin of chosen) {
      if (uin && !byUin.has(uin)) {
        byUin.set(uin, { uin, nick: uin });
      }
    }
    return [...byUin.values()].sort((a, b) => {
      const aChecked = chosen.has(a.uin) ? 0 : 1;
      const bChecked = chosen.has(b.uin) ? 0 : 1;
      if (aChecked !== bChecked) return aChecked - bChecked;
      return a.nick.localeCompare(b.nick, 'zh-CN');
    });
  }, [friendsQuery.data, pet.sparkRoster, chosen]);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return pool;
    return pool.filter((f) => f.nick.toLowerCase().includes(q) || f.uin.includes(q));
  }, [pool, query]);

  const subtitle = useMemo(() => {
    if (which === 'hire') {
      return mode === 'wl'
        ? '白名单模式：开工雇人时只从勾选的好友里挑；一个都不勾 = 不限。'
        : '黑名单模式：开工雇人时不雇勾选的好友；一个都不勾 = 不限。';
    }
    if (which === 'spark') {
      return mode === 'wl'
        ? '白名单模式：只踩名单里的人；一个都不勾 = 踩所有好友。'
        : '黑名单模式：名单里的人永不踩、不回踩、不提醒。';
    }
    return mode === 'wl'
      ? '白名单模式：只和勾选的好友互动（PK、照顾、互踩）；一个都不勾 = 不限。'
      : '黑名单模式：勾选的好友不会被互动（PK、照顾、互踩）。';
  }, [which, mode]);

  const applyManualUins = () => {
    const parsed = manualText
      .split(/[\n,\s]+/)
      .map((s) => s.trim())
      .filter(Boolean);
    if (parsed.length === 0) return;
    setChosen((prev) => new Set([...prev, ...parsed]));
    setManualText('');
    setShowManual(false);
  };

  const allFilteredSelected = filtered.length > 0 && filtered.every((f) => chosen.has(f.uin));

  return (
    <PetSheet
      variant="modal"
      zIndexClass="z-[60]"
      title={which === 'hire' ? '雇佣名单' : which === 'spark' ? '火花名单' : '互动名单'}
      subtitle={subtitle}
      onClose={onClose}
      headerActions={
        <Button
          variant="secondary"
          size="sm"
          loading={refreshing}
          icon={<RefreshCw className="h-3.5 w-3.5" />}
          onClick={refreshFriends}
        >
          刷新
        </Button>
      }
    >
      <div className="aev-scroll flex-1 overflow-y-auto px-5 py-4 space-y-3">
        <SegmentedControl
          value={mode}
          onChange={(v) => setMode(v as 'wl' | 'bl')}
          options={[
            { value: 'wl', label: '白名单' },
            { value: 'bl', label: '黑名单' },
          ]}
        />

        <div className="text-[12px]" style={{ color: C.muted }}>
          {mode === 'wl'
            ? '白名单：只对名单里的好友生效（留空 = 不限）。'
            : '黑名单：名单里的好友会被排除（留空 = 不限）。'}
        </div>

        <label className="relative block">
          <Search className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-[var(--label-tertiary)]" />
          <input
            type="search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="搜昵称或 QQ 号"
            className="aev-input !h-9 !pl-8 !pr-8 text-[13px]"
          />
          {query && (
            <button
              type="button"
              onClick={() => setQuery('')}
              aria-label="清空搜索"
              className="absolute right-2.5 top-1/2 -translate-y-1/2 rounded-full p-0.5 text-[var(--label-tertiary)] hover:text-[var(--label-primary)]"
            >
              <X className="h-3 w-3" />
            </button>
          )}
        </label>

        <div className="flex items-center justify-between px-1 text-[12px]" style={{ color: C.muted }}>
          <span>
            已勾选 {chosen.size} 人 · 共 {filtered.length} 位
          </span>
          <div className="flex items-center gap-3">
            <button
              type="button"
              style={{ color: C.accent }}
              onClick={() => setShowManual((v) => !v)}
            >
              {showManual ? '收起手动输入' : '手动加 QQ'}
            </button>
            {filtered.length > 0 && (
              <button
                type="button"
                style={{ color: C.accent }}
                onClick={() => {
                  const next = new Set(chosen);
                  if (allFilteredSelected) {
                    for (const f of filtered) next.delete(f.uin);
                  } else {
                    for (const f of filtered) next.add(f.uin);
                  }
                  setChosen(next);
                }}
              >
                {allFilteredSelected ? '全不选' : '全选当前'}
              </button>
            )}
            {chosen.size > 0 && (
              <button
                type="button"
                style={{ color: C.danger }}
                onClick={() => setChosen(new Set())}
              >
                清空
              </button>
            )}
          </div>
        </div>

        {showManual && (
          <div className="rounded-[12px] p-3 space-y-2" style={{ background: C.sunken }}>
            <textarea
              rows={2}
              className="aev-input w-full text-[12px]"
              placeholder="输入或粘贴 QQ 号，用逗号或换行分隔"
              value={manualText}
              onChange={(e) => setManualText(e.target.value)}
            />
            <div className="flex justify-end">
              <Button variant="secondary" size="sm" onClick={applyManualUins}>
                添加到勾选
              </Button>
            </div>
          </div>
        )}

        <div
          className="max-h-[280px] overflow-y-auto rounded-[12px]"
          style={{ border: `1px solid ${C.line}` }}
        >
          {friendsQuery.isLoading && pool.length === 0 ? (
            <div className="px-3 py-6 text-center text-[12px]" style={{ color: C.muted }}>
              正在读取好友列表…
            </div>
          ) : filtered.length === 0 ? (
            <div className="px-3 py-6 text-center text-[12px]" style={{ color: C.muted }}>
              {pool.length === 0
                ? '还没有好友列表缓存，可点右上角「刷新」或先手动加 QQ 号。'
                : '没有匹配的好友'}
            </div>
          ) : (
            filtered.map((f) => {
              const checked = chosen.has(f.uin);
              return (
                <label
                  key={f.uin}
                  className="flex cursor-pointer items-center gap-2.5 border-b px-3 py-2 text-[13px] last:border-b-0 hover:bg-[var(--bg-sunken)]"
                  style={{ borderColor: C.line }}
                >
                  <input
                    type="checkbox"
                    checked={checked}
                    onChange={(e) => {
                      const next = new Set(chosen);
                      if (e.target.checked) next.add(f.uin);
                      else next.delete(f.uin);
                      setChosen(next);
                    }}
                  />
                  <span className="min-w-0 flex-1 truncate font-medium text-[var(--label-primary)]">
                    {f.nick}
                  </span>
                  <span className="aev-tnum shrink-0 text-[12px]" style={{ color: C.muted }}>
                    {f.uin}
                  </span>
                </label>
              );
            })
          )}
        </div>
      </div>

      <div className="flex items-center justify-end gap-2 border-t border-[var(--line-subtle)] bg-[var(--bg-elevated)] px-5 py-3.5">
        <Button variant="secondary" size="sm" onClick={onClose}>
          取消
        </Button>
        <Button
          variant="primary"
          size="sm"
          onClick={() => {
            onSave([...chosen], mode);
            onClose();
          }}
        >
          保存名单
        </Button>
      </div>
    </PetSheet>
  );
}
