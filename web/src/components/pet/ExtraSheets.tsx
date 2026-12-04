import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { api, PetOverviewDto } from '../../api';
import { queryKeys } from '../../lib/queryKeys';
import { C, parseCsvLine } from './petUtils';
import { Button } from '../ui/Button';
import { PetSheet } from './PetPrimitives';

export function FriendCacheSheet({
  pet,
  onClose,
  onSaved,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  onSaved: () => void;
}) {
  const friendsQuery = useQuery({
    queryKey: queryKeys.petFriends(pet.uin),
    queryFn: () => api.petFriends(pet.uin),
    staleTime: 60_000,
    retry: false,
  });
  const [draft, setDraft] = useState<Record<string, { remark: string; group: string; nick?: string; petId?: string }>>({});
  const [query, setQuery] = useState('');
  const [msg, setMsg] = useState('');
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    const next: Record<string, { remark: string; group: string; nick?: string; petId?: string }> = {};
    for (const f of friendsQuery.data ?? []) {
      next[f.uin] = { remark: f.remark ?? '', group: f.group ?? '', nick: f.nick, petId: f.petId };
    }
    setDraft(next);
  }, [friendsQuery.data]);

  const rows = (friendsQuery.data ?? [])
    .filter((f) => {
      const q = query.trim().toLowerCase();
      return (
        q === '' ||
        f.nick.toLowerCase().includes(q) ||
        f.uin.includes(q) ||
        (f.remark ?? '').toLowerCase().includes(q) ||
        (f.group ?? '').toLowerCase().includes(q)
      );
    })
    .slice(0, 200);

  const save = async () => {
    setSaving(true);
    try {
      await api.petSaveFriendMeta(
        pet.uin,
        Object.entries(draft).map(([uin, v]) => {
          const f = (friendsQuery.data ?? []).find((x) => x.uin === uin);
          return { uin, nick: v.nick ?? f?.nick ?? '', petId: v.petId ?? f?.petId ?? '', remark: v.remark, group: v.group };
        }),
      );
      setMsg(`已保存 ${Object.keys(draft).length} 人的备注/分组`);
      onSaved();
    } catch (e) {
      setMsg(`保存失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setSaving(false);
    }
  };

  const exportCsv = () => {
    const header = ['uin', 'nick', 'petId', 'remark', 'group'];
    const esc = (v: string) => `"${v.replace(/"/g, '""')}"`;
    const lines = [
      header.join(','),
      ...(friendsQuery.data ?? []).map((f) => {
        const d = draft[f.uin] ?? { remark: f.remark ?? '', group: f.group ?? '' };
        return [f.uin, f.nick, f.petId, d.remark, d.group].map(esc).join(',');
      }),
    ];
    const blob = new Blob(['\ufeff' + lines.join('\n')], { type: 'text/csv;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `pet-friends-${pet.uin}.csv`;
    a.click();
    URL.revokeObjectURL(url);
  };

  const importCsv = async (file: File) => {
    const text = await file.text();
    const lines = text.replace(/^\ufeff/, '').split(/\r?\n/).filter(Boolean);
    if (lines.length === 0) return;
    const header = parseCsvLine(lines[0]).map((h) => h.toLowerCase());
    const ui = header.indexOf('uin');
    const ri = header.indexOf('remark');
    const gi = header.indexOf('group');
    const ni = header.indexOf('nick');
    const pi = header.indexOf('petid');
    if (ui < 0) {
      setMsg('CSV 缺少 uin 列');
      return;
    }
    const imported: Record<string, { remark: string; group: string; nick?: string; petId?: string }> = {};
    for (const line of lines.slice(1)) {
      const cells = parseCsvLine(line);
      const uin = cells[ui] ?? '';
      if (!/^\d+$/.test(uin)) continue;
      imported[uin] = {
        remark: ri >= 0 ? (cells[ri] ?? '') : '',
        group: gi >= 0 ? (cells[gi] ?? '') : '',
        nick: ni >= 0 ? (cells[ni] ?? '') : '',
        petId: pi >= 0 ? (cells[pi] ?? '') : '',
      };
    }
    const merged = { ...draft, ...imported };
    setDraft(merged);
    setSaving(true);
    try {
      await api.petSaveFriendMeta(
        pet.uin,
        Object.entries(merged).map(([uin, v]) => {
          const f = (friendsQuery.data ?? []).find((x) => x.uin === uin);
          return { uin, nick: v.nick ?? f?.nick ?? '', petId: v.petId ?? f?.petId ?? '', remark: v.remark, group: v.group };
        }),
      );
      setMsg(`已导入并保存 ${Object.keys(imported).length} 人`);
      onSaved();
    } catch (e) {
      setMsg(`导入失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setSaving(false);
    }
  };

  return (
    <PetSheet zIndexClass="z-[60]" title="好友备注 / 分组" subtitle={`${friendsQuery.data?.length ?? 0} 人 · 本地缓存`} onClose={onClose}>
      <div className="ui-scroll flex-1 overflow-y-auto px-5 pb-10">
        <div className="mt-3 flex gap-2">
          <input className="ui-input" placeholder="搜昵称 / QQ / 备注 / 分组" value={query} onChange={(e) => setQuery(e.target.value)} />
        </div>
        <div className="mt-2 flex flex-wrap items-center gap-2 text-[12px]">
          <Button variant="secondary" size="sm" loading={saving} onClick={save}>
            {saving ? '保存中…' : '保存备注/分组'}
          </Button>
          <button type="button" className="text-[12px]" style={{ color: C.accent }} onClick={exportCsv}>
            导出 CSV
          </button>
          <label className="cursor-pointer text-[12px]" style={{ color: C.accent }}>
            导入 CSV
            <input
              type="file"
              accept=".csv,text/csv"
              className="hidden"
              onChange={(e) => {
                const f = e.target.files?.[0];
                if (f) void importCsv(f);
                e.target.value = '';
              }}
            />
          </label>
        </div>
        {msg && (
          <div className="mt-1 text-[12px]" style={{ color: C.muted }}>
            {msg}
          </div>
        )}

        <div className="mt-3 rounded-[22px] py-1" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          {rows.map((f) => {
            const d = draft[f.uin] ?? { remark: '', group: '' };
            return (
              <div key={f.uin} className="border-b px-3 py-2 last:border-b-0" style={{ borderColor: C.line }}>
                <div className="flex items-center gap-2">
                  <span className="min-w-0 flex-1 truncate text-[13px] font-medium">{f.nick || f.uin}</span>
                  <span className="tabular-nums text-[12px]" style={{ color: C.muted }}>
                    {f.uin}
                  </span>
                </div>
                <div className="mt-1 flex gap-2">
                  <input
                    className="ui-input !py-1 text-[12px]"
                    placeholder="备注"
                    value={d.remark}
                    onChange={(e) => setDraft((prev) => ({ ...prev, [f.uin]: { ...d, remark: e.target.value } }))}
                  />
                  <input
                    className="ui-input !py-1 text-[12px]"
                    placeholder="分组"
                    value={d.group}
                    onChange={(e) => setDraft((prev) => ({ ...prev, [f.uin]: { ...d, group: e.target.value } }))}
                  />
                </div>
              </div>
            );
          })}
          {rows.length === 0 && (
            <div className="px-3 py-5 text-[13px]" style={{ color: C.muted }}>
              没有匹配的好友；先在火花页刷新好友池。
            </div>
          )}
        </div>
      </div>
    </PetSheet>
  );
}
