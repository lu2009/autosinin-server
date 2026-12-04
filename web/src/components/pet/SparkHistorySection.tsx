import { useMemo, useState } from 'react';
import type { PetSparkDayDto, PetSparkFriendHistoryDto } from '../../api';
import { FriendSearchInput, matchesFriendQuery } from './FriendPrimitives';
import { C } from './petUtils';

interface SparkHistorySectionProps {
  uin: string;
  sparkHistory: PetSparkDayDto[];
  sparkFriendHistory: PetSparkFriendHistoryDto[];
}

export function SparkHistorySection({
  uin,
  sparkHistory,
  sparkFriendHistory,
}: SparkHistorySectionProps) {
  const [historyQuery, setHistoryQuery] = useState('');
  const [historyOnlyRisk, setHistoryOnlyRisk] = useState(false);

  const historyRows = useMemo(
    () =>
      sparkFriendHistory
        .filter((h) => (!historyOnlyRisk || h.atRisk) && matchesFriendQuery(h.nick, h.uin, historyQuery))
        .reverse(),
    [sparkFriendHistory, historyOnlyRisk, historyQuery],
  );

  const exportCsv = () => {
    const header = ['day', 'uin', 'nick', 'stage', 'days', 'gapDays', 'pokedToday', 'atRisk'];
    const esc = (v: string | number | boolean) => `"${String(v).replace(/"/g, '""')}"`;
    const lines = [
      header.join(','),
      ...historyRows.map((h) =>
        [h.day, h.uin, h.nick, h.stage, h.days, h.gapDays, h.pokedToday, h.atRisk]
          .map(esc)
          .join(','),
      ),
    ];
    const blob = new Blob(['\ufeff' + lines.join('\n')], { type: 'text/csv;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `pet-spark-history-${uin}.csv`;
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <>
      {sparkHistory.length > 0 && (
        <div
          className="mt-3 rounded-[20px] px-4 py-2"
          style={{ background: C.surface, border: `1px solid ${C.line}` }}
        >
          <div className="pb-1 text-[12px]" style={{ color: C.muted }}>
            最近 7 天
          </div>
          {sparkHistory.slice(-7).map((d) => (
            <div key={d.day} className="flex items-center gap-2 py-1 text-[12px]">
              <span className="tabular-nums w-[64px]" style={{ color: C.muted }}>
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

      <div
        className="mt-3 rounded-[20px] px-4 py-2"
        style={{ background: C.surface, border: `1px solid ${C.line}` }}
      >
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
              onClick={exportCsv}
            >
              导出 CSV
            </button>
            <label className="flex items-center gap-1 text-[12px]" style={{ color: C.muted }}>
              <input
                type="checkbox"
                checked={historyOnlyRisk}
                onChange={(e) => setHistoryOnlyRisk(e.target.checked)}
              />
              仅断火
            </label>
          </div>
        </div>
        <FriendSearchInput
          value={historyQuery}
          onChange={setHistoryQuery}
          compact
          className="mb-2"
        />
        {historyRows.map((h) => (
          <div
            key={`${h.day}-${h.uin}`}
            className="flex items-center gap-2 border-t py-1 text-[12px]"
            style={{ borderColor: C.line }}
          >
            <span className="tabular-nums w-[64px]" style={{ color: C.muted }}>
              {h.day.slice(5)}
            </span>
            <span className="min-w-0 flex-1 truncate">{h.nick || h.uin}</span>
            <span style={{ color: h.atRisk ? C.danger : C.muted }}>
              {h.atRisk
                ? h.gapDays >= 0
                  ? `${h.gapDays} 天`
                  : '待重燃'
                : h.pokedToday
                  ? '已踩'
                  : '未踩'}
            </span>
          </div>
        ))}
        {historyRows.length === 0 && (
          <div className="py-2 text-[12px]" style={{ color: C.muted }}>
            没有匹配的记录
          </div>
        )}
      </div>
    </>
  );
}
