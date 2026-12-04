import type { ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import type { PetOverviewDto } from '../../api';
import { queryKeys } from '../../lib/queryKeys';
import { ErrorBoundary } from '../ui/ErrorBoundary';
import { DiagnosticsSheet } from './DiagnosticsSheet';
import { FriendCacheSheet } from './ExtraSheets';
import { PetDrawerShell } from './PetPrimitives';
import { PkSheet } from './PkSheet';
import { ScheduleSheet } from './ScheduleSheet';
import { SettingsSheet } from './SettingsSheet';
import { SparkSheet } from './SparkSheet';
import { type usePetActions } from './usePetActions';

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
          </ErrorBoundary>
        </PetDrawerShell>
      )}

      {friendCacheOpen && (
        <ErrorBoundary resetKey={`${pet.uin}:friendCache`} compact onReset={() => setFriendCacheOpen(false)}>
          <FriendCacheSheet
            pet={pet}
            onClose={() => setFriendCacheOpen(false)}
            onSaved={() => queryClient.invalidateQueries({ queryKey: queryKeys.petFriends(pet.uin) })}
          />
        </ErrorBoundary>
      )}
    </>
  );
}
