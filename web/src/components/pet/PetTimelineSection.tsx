import { useEffect, useMemo, useState } from 'react';
import { PetOverviewDto } from '../../api';
import { GroupedList } from '../ui/GroupedList';
import { TimelineRow } from './PetPrimitives';
import { C, groupTimeline, kindLabel } from './petUtils';

export function PetTimelineSection({
  pet,
  remainMs,
}: {
  pet: PetOverviewDto;
  remainMs: number;
}) {
  const [expanded, setExpanded] = useState(false);
  const [kindFilter, setKindFilter] = useState<string>('all');

  useEffect(() => {
    setExpanded(false);
    setKindFilter('all');
  }, [pet.uin]);

  const availableKinds = useMemo(() => {
    const seen = new Set<string>();
    for (const e of pet.timeline) {
      if (e.kind) seen.add(e.kind);
    }
    return Array.from(seen);
  }, [pet.timeline]);

  const filteredEvents = useMemo(() => {
    if (kindFilter === 'all') return pet.timeline;
    return pet.timeline.filter((e) => e.kind === kindFilter);
  }, [pet.timeline, kindFilter]);

  const groupedTimeline = useMemo(
    () => groupTimeline([...filteredEvents].reverse()).slice(0, 30),
    [filteredEvents],
  );
  const visibleTimeline = expanded ? groupedTimeline : groupedTimeline.slice(0, 8);
  const pending = pet.pending;

  return (
    <GroupedList
      title="今日动态"
      subtitle={
        filteredEvents.length > 0
          ? groupedTimeline.length < filteredEvents.length
            ? `共 ${filteredEvents.length} 条（已合并为 ${groupedTimeline.length} 组）`
            : `共 ${filteredEvents.length} 条记录`
          : undefined
      }
      trailing={
        groupedTimeline.length > 8 ? (
          <button
            type="button"
            onClick={() => setExpanded((v) => !v)}
            className="text-[12px] font-medium text-[var(--tint-blue)] hover:underline"
          >
            {expanded ? '收起' : `展开全部 (${groupedTimeline.length})`}
          </button>
        ) : undefined
      }
    >
      {availableKinds.length >= 2 && (
        <div
          className="flex flex-wrap items-center gap-1.5 border-b px-4 py-2.5"
          style={{ borderColor: C.line }}
        >
          {(['all', ...availableKinds] as const).map((k) => {
            const active = kindFilter === k;
            return (
              <button
                key={k}
                type="button"
                onClick={() => {
                  setKindFilter(k);
                  setExpanded(false);
                }}
                className="rounded-full px-2.5 py-0.5 text-[12px] font-medium transition-colors"
                style={{
                  background: active
                    ? `color-mix(in srgb, ${C.accent} 15%, transparent)`
                    : C.sunken,
                  color: active ? C.accent : C.muted,
                }}
              >
                {k === 'all' ? '全部' : kindLabel(k)}
              </button>
            );
          })}
        </div>
      )}

      {visibleTimeline.length === 0 ? (
        <div className="px-5 py-8 text-center text-[13px] text-[var(--label-tertiary)]">
          {kindFilter === 'all' ? '今天还没有动态记录' : `今天还没有「${kindLabel(kindFilter)}」记录`}
        </div>
      ) : (
        <div className="py-1.5">
          {visibleTimeline.map((g, i) => {
            const e = g.head;
            const live =
              kindFilter === 'all' &&
              i === 0 &&
              pending != null &&
              pending.kind === e.kind &&
              (!e.name || e.name === pending.name) &&
              remainMs > 0;
            return (
              <TimelineRow
                key={`${e.atMs}-${i}`}
                event={e}
                count={g.count}
                totalSeconds={g.totalSeconds}
                tailAtMs={g.tail.atMs}
                live={live}
                last={i === visibleTimeline.length - 1}
              />
            );
          })}
        </div>
      )}
    </GroupedList>
  );
}
