import { useEffect, useMemo, useState } from 'react';
import { PetOverviewDto } from '../../api';
import { GroupedList } from '../ui/GroupedList';
import { TimelineRow } from './PetPrimitives';
import { groupTimeline } from './petUtils';

export function PetTimelineSection({
  pet,
  remainMs,
}: {
  pet: PetOverviewDto;
  remainMs: number;
}) {
  const [expanded, setExpanded] = useState(false);

  useEffect(() => {
    setExpanded(false);
  }, [pet.uin]);

  const groupedTimeline = useMemo(
    () => groupTimeline([...pet.timeline].reverse()).slice(0, 30),
    [pet.timeline],
  );
  const visibleTimeline = expanded ? groupedTimeline : groupedTimeline.slice(0, 8);
  const pending = pet.pending;

  return (
    <GroupedList
      title="今日动态"
      subtitle={
        pet.timeline.length > 0
          ? groupedTimeline.length < pet.timeline.length
            ? `共 ${pet.timeline.length} 条（已合并为 ${groupedTimeline.length} 组）`
            : `共 ${pet.timeline.length} 条记录`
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
      {visibleTimeline.length === 0 ? (
        <div className="px-5 py-8 text-center text-[13px] text-[var(--label-tertiary)]">
          今天还没有动态记录
        </div>
      ) : (
        <div className="py-1.5">
          {visibleTimeline.map((g, i) => {
            const e = g.head;
            const live =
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
