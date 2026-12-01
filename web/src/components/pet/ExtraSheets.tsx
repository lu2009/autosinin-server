import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { api, PetOverviewDto } from '../../api';
import { C, clock, parseCsvLine } from './petUtils';
import { PetSheet } from './PetPrimitives';

export function AboutSheet({
  pet,
  onClose,
  notifyGranted,
  onEnableNotify,
  onPause,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  notifyGranted: boolean;
  onEnableNotify: () => void;
  onPause: (minutes: number) => void;
}) {
  return (
    <PetSheet title="关于" subtitle="AutoSinIn · QQ 宠物" onClose={onClose}>
      <div className="aev-scroll flex-1 overflow-y-auto px-5 pb-10">
        <div className="mt-4 rounded-[22px] px-4 py-4 text-[13px] leading-6" style={{ background: C.surface, border: `1px solid ${C.line}` }}>
          <div className="font-semibold">从 Autoqqpet 迁移的协议托管版</div>
          <div className="mt-1" style={{ color: C.muted }}>
            账号 {pet.uin} · {pet.petName || '未读到宠物'} · petId {pet.petId ? `${pet.petId.slice(0, 12)}…` : '—'}
          </div>
          <div className="mt-3" style={{ color: C.muted }}>
            已迁移：登录/面板/签到/信箱/道具/福袋/照顾/学工/冒险/PK/雇佣/好友/火花/日记/召回/排班/日报。 广告与宿主 UI 不迁移。
          </div>
        </div>
        <div className="mt-3 rounded-[22px] px-4 py-4 text-[12px] leading-6" style={{ background: C.surface, border: `1px solid ${C.line}`, color: C.muted }}>
          <div>
            调度：{pet.scheduler.running ? '运行中' : '已停'} · 账号在线：{pet.online ? '是' : '否'}
          </div>
          <div>
            窗口：{pet.dailyWindow || pet.windowStage || '无'} · 下次唤醒：{pet.nextWakeAtMs > 0 ? clock(pet.nextWakeAtMs) : '—'}
          </div>
          <div>文档：docs/PET_MIGRATION.md</div>
        </div>
        <div className="mt-3 rounded-[22px] px-4 py-4 text-[12px] leading-6" style={{ background: C.surface, border: `1px solid ${C.line}`, color: C.muted }}>
          <div className="text-[13px] font-semibold" style={{ color: C.ink }}>
            系统通知
          </div>
          <div className="mt-1">开启后，新的召回/被雇/疲劳/火花提醒会弹浏览器系统通知；页面需保持打开。</div>
          <button type="button" className="aev-btn aev-btn-secondary mt-3" onClick={onEnableNotify} disabled={notifyGranted}>
            {notifyGranted ? '通知已开启' : '开启浏览器通知'}
          </button>
        </div>
        <div className="mt-3 rounded-[22px] px-4 py-4 text-[12px] leading-6" style={{ background: C.surface, border: `1px solid ${C.line}`, color: C.muted }}>
          <div className="text-[13px] font-semibold" style={{ color: C.ink }}>
            远程暂停
          </div>
          <div className="mt-1">
            {pet.pausedUntilMs > Date.now()
              ? `暂停到 ${clock(pet.pausedUntilMs)}（${pet.pauseReason || '手动暂停'}）`
              : '服务端无法读取 Android 息屏状态，用这里做手动暂停替代。'}
          </div>
          <div className="mt-2 flex gap-2">
            <button type="button" className="aev-btn aev-btn-secondary" onClick={() => onPause(60)}>
              暂停 1 小时
            </button>
            <button type="button" className="aev-btn aev-btn-secondary" onClick={() => onPause(0)}>
              恢复
            </button>
          </div>
        </div>
      </div>
    </PetSheet>
  );
}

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
    queryKey: ['pet-friends', pet.uin],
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
    <PetSheet title="好友备注 / 分组" subtitle={`${friendsQuery.data?.length ?? 0} 人 · 本地缓存`} onClose={onClose}>
      <div className="aev-scroll flex-1 overflow-y-auto px-5 pb-10">
        <div className="mt-3 flex gap-2">
          <input className="aev-input" placeholder="搜昵称 / QQ / 备注 / 分组" value={query} onChange={(e) => setQuery(e.target.value)} />
        </div>
        <div className="mt-2 flex flex-wrap items-center gap-2 text-[12px]">
          <button type="button" className="aev-btn aev-btn-secondary" onClick={save} disabled={saving}>
            {saving ? '保存中…' : '保存备注/分组'}
          </button>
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
                  <span className="aev-tnum text-[11px]" style={{ color: C.muted }}>
                    {f.uin}
                  </span>
                </div>
                <div className="mt-1 flex gap-2">
                  <input
                    className="aev-input !py-1 text-[12px]"
                    placeholder="备注"
                    value={d.remark}
                    onChange={(e) => setDraft((prev) => ({ ...prev, [f.uin]: { ...d, remark: e.target.value } }))}
                  />
                  <input
                    className="aev-input !py-1 text-[12px]"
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
