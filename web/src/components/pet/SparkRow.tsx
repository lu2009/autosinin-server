import { C } from './petUtils';

export interface SparkRowModel {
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

interface SparkRowProps {
  row: SparkRowModel;
  listMode: 'bl' | 'wl';
  onPoke: (uin: string) => void;
  onToggleBlacklist: (uin: string, inList: boolean) => void;
}

export function SparkRow({ row: r, listMode, onPoke, onToggleBlacklist }: SparkRowProps) {
  const tint = stageTint(r);
  const toggleLabel = r.inList ? '移出' : listMode === 'wl' ? '加入' : '拉黑';
  return (
    <div
      className="flex items-center gap-2.5 border-b px-3 py-2.5 last:border-b-0"
      style={{ borderColor: C.line }}
    >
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
        className="ui-pill shrink-0"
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
}
