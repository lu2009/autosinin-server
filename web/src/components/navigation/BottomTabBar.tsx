import { useCallback, useLayoutEffect, useRef, useState } from 'react';
import { Activity, LayoutGrid, ListChecks, PawPrint } from 'lucide-react';
import type { AppTabKey } from '../../hooks/useAppNavigation';
import { hapticImpact } from '../../lib/nativeBridge';

interface BottomTabBarProps {
  activeTab: AppTabKey;
  onChange: (tab: AppTabKey) => void;
  issueCount?: number;
  todoCount?: number;
}

const TABS: Array<{
  key: AppTabKey;
  label: string;
  Icon: typeof LayoutGrid;
}> = [
  { key: 'overview', label: '概览', Icon: LayoutGrid },
  { key: 'tasks', label: '任务', Icon: ListChecks },
  { key: 'pet', label: '宠物', Icon: PawPrint },
  { key: 'activity', label: '记录', Icon: Activity },
];

export function BottomTabBar({
  activeTab,
  onChange,
  issueCount = 0,
  todoCount = 0,
}: BottomTabBarProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const tabRefs = useRef<Partial<Record<AppTabKey, HTMLButtonElement | null>>>({});
  const [indicator, setIndicator] = useState<{ left: number; width: number; ready: boolean }>({
    left: 0,
    width: 0,
    ready: false,
  });

  const syncIndicator = useCallback(() => {
    const el = tabRefs.current[activeTab];
    if (!el) return;
    setIndicator({
      left: el.offsetLeft,
      width: el.offsetWidth,
      ready: true,
    });
  }, [activeTab]);

  useLayoutEffect(() => {
    syncIndicator();
    const container = containerRef.current;
    if (!container || typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(syncIndicator);
    observer.observe(container);
    return () => observer.disconnect();
  }, [syncIndicator, issueCount, todoCount]);

  return (
    <>
      <div className="ui-bottom-vignette" aria-hidden="true" />
      <nav className="ui-bottom-dock" aria-label="主导航">
        <div ref={containerRef} className="ui-bottom-dock-inner">
          <span
            aria-hidden="true"
            className="ui-dock-indicator"
            style={{
              width: `${indicator.width}px`,
              transform: `translate3d(${indicator.left}px, 0, 0)`,
              opacity: indicator.ready ? 1 : 0,
            }}
          />
          {TABS.map(({ key, label, Icon }) => {
            const active = activeTab === key;
            const badge =
              key === 'overview' && issueCount > 0
                ? { count: issueCount, tone: 'warning' as const }
                : key === 'tasks' && todoCount > 0
                  ? { count: todoCount, tone: 'accent' as const }
                  : null;

            return (
              <button
                key={key}
                ref={(node) => {
                  tabRefs.current[key] = node;
                }}
                type="button"
                onClick={() => {
                  if (!active) hapticImpact('LIGHT');
                  onChange(key);
                }}
                aria-current={active ? 'page' : undefined}
                data-active={active ? 'true' : undefined}
                className="ui-dock-tab flex min-h-[48px] flex-1 flex-col items-center justify-center gap-0.5 rounded-full px-2.5 py-1.5 md:min-h-[44px] md:min-w-[88px] md:flex-none md:flex-row md:gap-2 md:px-4"
              >
                <span className="relative inline-flex items-center justify-center">
                  <Icon className="h-[18px] w-[18px] md:h-4 md:w-4" />
                  {badge && (
                    <span
                      className={`tabular-nums absolute -top-1.5 -right-2.5 flex h-4 min-w-[16px] items-center justify-center rounded-full px-1 text-[12px] font-semibold leading-none md:hidden ${
                        badge.tone === 'warning'
                          ? 'bg-[var(--tint-orange)] text-white'
                          : 'bg-[var(--tint-blue)] text-white'
                      }`}
                    >
                      {badge.count > 99 ? '99+' : badge.count}
                    </span>
                  )}
                </span>
                <span className="text-[12px] leading-none md:text-[13px]">{label}</span>
                {badge && (
                  <span
                    className={`tabular-nums hidden rounded-full px-1.5 py-0.5 text-[12px] font-semibold leading-none md:inline-flex ${
                      badge.tone === 'warning'
                        ? 'bg-[var(--tint-orange-soft)] text-[var(--tint-orange-text)]'
                        : 'bg-[var(--tint-blue-soft)] text-[var(--tint-blue)]'
                    }`}
                  >
                    {badge.count}
                  </span>
                )}
              </button>
            );
          })}
        </div>
      </nav>
    </>
  );
}
