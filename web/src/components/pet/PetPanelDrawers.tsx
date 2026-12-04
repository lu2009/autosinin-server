import { Suspense, lazy, type ComponentType, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import type { PetOverviewDto } from '../../api';
import { queryKeys } from '../../lib/queryKeys';
import { ErrorBoundary } from '../ui/ErrorBoundary';
import { PetDrawerShell } from './PetPrimitives';
import { type usePetActions } from './usePetActions';

function lazyWithRetry<T extends ComponentType<any>>(
  loader: () => Promise<{ default: T }>,
) {
  return lazy(async () => {
    try {
      return await loader();
    } catch (firstErr) {
      await new Promise((r) => window.setTimeout(r, 250));
      try {
        return await loader();
      } catch {
        throw firstErr;
      }
    }
  });
}

const SettingsSheet = lazyWithRetry(() =>
  import('./SettingsSheet').then((m) => ({ default: m.SettingsSheet })),
);
const DiagnosticsSheet = lazyWithRetry(() =>
  import('./DiagnosticsSheet').then((m) => ({ default: m.DiagnosticsSheet })),
);
const ScheduleSheet = lazyWithRetry(() =>
  import('./ScheduleSheet').then((m) => ({ default: m.ScheduleSheet })),
);
const SparkSheet = lazyWithRetry(() =>
  import('./SparkSheet').then((m) => ({ default: m.SparkSheet })),
);
const PkSheet = lazyWithRetry(() =>
  import('./PkSheet').then((m) => ({ default: m.PkSheet })),
);
const FriendCacheSheet = lazyWithRetry(() =>
  import('./ExtraSheets').then((m) => ({ default: m.FriendCacheSheet })),
);

export type ActivePetDrawer = null | 'settings' | 'schedule' | 'spark' | 'pk' | 'diag';

interface PetPanelDrawersProps {
  pet: PetOverviewDto;
  drawer: ActivePetDrawer;
  setDrawer: (d: ActivePetDrawer) => void;
  drawerReturnTo: 'settings' | null;
  setDrawerReturnTo: (v: 'settings' | null) => void;
  isOpsDrawer: boolean;
  drawerNavNode: ReactNode;
  scheduleEditing: boolean;
  settingsGroup: string | null;
  setSettingsGroup: (v: string | null) => void;
  friendCacheOpen: boolean;
  setFriendCacheOpen: (v: boolean) => void;
  notifyGranted: boolean;
  onEnableNotify: () => void;
  onDirtyChange?: (dirty: boolean) => void;
  actions: ReturnType<typeof usePetActions>;
}

export function PetPanelDrawers({
  pet,
  drawer,
  setDrawer,
  drawerReturnTo,
  setDrawerReturnTo,
  isOpsDrawer,
  drawerNavNode,
  scheduleEditing,
  settingsGroup,
  setSettingsGroup,
  friendCacheOpen,
  setFriendCacheOpen,
  notifyGranted,
  onEnableNotify: enableNotify,
  onDirtyChange,
  actions,
}: PetPanelDrawersProps) {
  const queryClient = useQueryClient();
  const {
    applyMutation,
    runMutation,
    pkMutation,
    apply,
    saveSchedule,
    refreshCatalog,
    unblockPk,
    dismissAlert,
    resetSchedule,
    refreshSparks,
    pokeSpark,
    pausePet,
    pokeSparkMany,
    toggleSparkBlacklist,
    setSparkBlacklist,
  } = actions;

  const closeAllDrawers = () => {
    setDrawer(null);
    setDrawerReturnTo(null);
  };

  return (
    <>
      {drawer !== null && (
        <PetDrawerShell
          onClose={closeAllDrawers}
          nav={drawerNavNode}
          backLabel={drawerReturnTo === 'settings' && isOpsDrawer ? '返回设置' : undefined}
          onBack={
            drawerReturnTo === 'settings' && isOpsDrawer
              ? () => {
                  setDrawerReturnTo(null);
                  setDrawer('settings');
                }
              : undefined
          }
        >
          <ErrorBoundary resetKey={`${pet.uin}:${drawer}`} compact>
            <Suspense
              fallback={
                <div className="flex flex-1 items-center justify-center text-[13px] text-[var(--label-tertiary)]">
                  加载中…
                </div>
              }
            >
              {drawer === 'settings' && (
                <SettingsSheet
                  pet={pet}
                  onClose={closeAllDrawers}
                  onOpenSpark={() => {
                    setDrawerReturnTo('settings');
                    setDrawer('spark');
                  }}
                  onOpenPk={() => {
                    setDrawerReturnTo('settings');
                    setDrawer('pk');
                  }}
                  saving={applyMutation.isPending}
                  onSave={(next) => {
                    applyMutation.mutate(next);
                  }}
                  onRun={() => runMutation.mutate()}
                  running={runMutation.isPending}
                  onPause={pausePet}
                  initialGroup={settingsGroup}
                  onInitialGroupConsumed={() => setSettingsGroup(null)}
                  saveError={
                    applyMutation.error instanceof Error
                      ? applyMutation.error.message
                      : applyMutation.error
                        ? String(applyMutation.error)
                        : undefined
                  }
                />
              )}

              {drawer === 'schedule' && (
                <ScheduleSheet
                  pet={pet}
                  onClose={() => setDrawer(null)}
                  startEditing={scheduleEditing}
                  onSaveSchedule={saveSchedule}
                  onRefreshCatalog={refreshCatalog}
                  onResetSchedule={resetSchedule}
                  onDirtyChange={onDirtyChange}
                />
              )}

              {drawer === 'spark' && (
                <SparkSheet
                  pet={pet}
                  onClose={() => setDrawer(null)}
                  onPoke={pokeSpark}
                  onToggleBlacklist={toggleSparkBlacklist}
                  onSetBlacklist={setSparkBlacklist}
                  onChangeListMode={(sparkListMode) => apply({ sparkListMode })}
                  onUpdateConfig={apply}
                  onOpenFriendCache={() => setFriendCacheOpen(true)}
                  onPokeMany={pokeSparkMany}
                  onRefreshSparks={refreshSparks}
                />
              )}

              {drawer === 'pk' && (
                <PkSheet
                  pet={pet}
                  onClose={closeAllDrawers}
                  onUpdateConfig={apply}
                  onUnblock={unblockPk}
                  onPkNow={async () => {
                    await pkMutation.mutateAsync();
                  }}
                  pkPending={pkMutation.isPending}
                />
              )}

              {drawer === 'diag' && (
                <DiagnosticsSheet
                  pet={pet}
                  onClose={closeAllDrawers}
                  onDismissAlert={dismissAlert}
                  notifyGranted={notifyGranted}
                  onEnableNotify={enableNotify}
                />
              )}
            </Suspense>
          </ErrorBoundary>
        </PetDrawerShell>
      )}

      {friendCacheOpen && (
        <ErrorBoundary resetKey={`${pet.uin}:friendCache`} compact onReset={() => setFriendCacheOpen(false)}>
          <Suspense fallback={null}>
            <FriendCacheSheet
              pet={pet}
              onClose={() => setFriendCacheOpen(false)}
              onSaved={() => queryClient.invalidateQueries({ queryKey: queryKeys.petFriends(pet.uin) })}
            />
          </Suspense>
        </ErrorBoundary>
      )}
    </>
  );
}
