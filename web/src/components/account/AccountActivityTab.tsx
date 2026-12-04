import { AlertCircle, CheckCircle2, Clock3 } from 'lucide-react';
import type { TaskRunDto } from '../../api';
import { Badge } from '../ui/Badge';
import { GroupedList } from '../ui/GroupedList';
import { formatAccountTime } from './AccountTasksTab';

interface AccountActivityTabProps {
  runs: TaskRunDto[];
}

export function AccountActivityTab({ runs }: AccountActivityTabProps) {
  return (
    <GroupedList title="执行记录" subtitle={`最近 ${runs.length} 次任务运行时间线`}>
      {runs.length > 0 ? (
        <div className="px-4 py-3 sm:px-5">
          {runs.map((run, idx) => {
            const isLast = idx === runs.length - 1;
            const StatusIcon = run.ok ? CheckCircle2 : run.pending ? Clock3 : AlertCircle;
            const bg = run.ok
              ? 'var(--tint-green-soft)'
              : run.pending
                ? 'var(--tint-orange-soft)'
                : 'var(--tint-red-soft)';
            const fg = run.ok
              ? 'var(--tint-green-text)'
              : run.pending
                ? 'var(--tint-orange-text)'
                : 'var(--tint-red-text)';
            const tone = run.ok ? 'success' : run.pending ? 'warning' : 'danger';
            const label = run.ok ? '成功' : run.pending ? '待对账' : '失败';

            return (
              <div key={run.id} className="relative flex gap-3.5 pb-4 last:pb-1">
                {!isLast && (
                  <span
                    aria-hidden="true"
                    className="absolute top-9 bottom-0 left-[15px] w-px bg-[var(--line-subtle)]"
                  />
                )}
                <div
                  className="relative z-10 mt-0.5 grid h-8 w-8 shrink-0 place-items-center rounded-full"
                  style={{ backgroundColor: bg, color: fg }}
                >
                  <StatusIcon className="h-4 w-4" />
                </div>
                <div className="min-w-0 flex-1 rounded-[12px] border border-[var(--line-subtle)] bg-[var(--bg-canvas)]/55 px-3.5 py-2.5">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="text-[14px] font-medium text-[var(--label-primary)]">
                        {run.taskKey}
                      </span>
                      <Badge tone={tone}>{label}</Badge>
                    </div>
                    <div className="flex items-center gap-2">
                      <span className="tabular-nums rounded-full bg-[var(--bg-sunken)] px-2 py-0.5 text-[12px] text-[var(--label-secondary)]">
                        {(run.durationMs / 1000).toFixed(1)}s
                      </span>
                      <time className="tabular-nums text-[12px] text-[var(--label-tertiary)]">
                        {formatAccountTime(run.createdAt)}
                      </time>
                    </div>
                  </div>
                  <p className="mt-1 text-[12px] leading-5 text-[var(--label-secondary)]">
                    {run.detail || '无附加信息'}
                  </p>
                </div>
              </div>
            );
          })}
        </div>
      ) : (
        <p className="px-5 py-10 text-center text-[13px] text-[var(--label-tertiary)]">
          还没有执行记录
        </p>
      )}
    </GroupedList>
  );
}
