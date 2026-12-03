import { Suspense, lazy, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { PetOverviewDto } from '../../api';
import { PetDrawerShell } from './PetPrimitives';
import { type usePetActions } from './usePetActions';

const SettingsSheet = lazy(() => import('./SettingsSheet').then((m) => ({ default: m.SettingsSheet })));
const DiagnosticsSheet = lazy(() => import('./DiagnosticsSheet').then((m) => ({ default: m.DiagnosticsSheet })));
const ScheduleSheet = lazy(() => import('./ScheduleSheet').then((m) => ({ default: m.ScheduleSheet })));
const SparkSheet = lazy(() => import('./SparkSheet').then((m) => ({ default: m.SparkSheet })));
const PkSheet = lazy(() => import('./PkSheet').then((m) => ({ default: m.PkSheet })));
const FriendCacheSheet = lazy(() => import('./ExtraSheets').then((m) => ({ default: m.FriendCacheSheet })));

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
  toast: { id: number; text: string; tone: 'info' | 'success' | 'danger' } | null;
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
  toast,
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

  return (
    <>
      {drawer !== null && (
        <PetDrawerShell
          onClose={() => {
            setDrawer(null);
            setDrawerReturnTo(null);
          }}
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
            onClose={() => {
              setDrawer(null);
              setDrawerReturnTo(null);
            }}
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
            onClose={() => {
              setDrawer(null);
              setDrawerReturnTo(null);
            }}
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
            onClose={() => {
              setDrawer(null);
              setDrawerReturnTo(null);
            }}
            onDismissAlert={dismissAlert}
            notifyGranted={notifyGranted}
            onEnableNotify={enableNotify}
          />
        )}
          </Suspense>
        </PetDrawerShell>
      )}

      {friendCacheOpen && (
        <Suspense fallback={null}>
        <FriendCacheSheet
          pet={pet}
          onClose={() => setFriendCacheOpen(false)}
          onSaved={() => queryClient.invalidateQueries({ queryKey: ['pet-friends', pet.uin] })}
        />
        </Suspense>
      )}

      {toast && (
        <div
          role="status"
          aria-live="polite"
          className="pointer-events-none fixed bottom-6 left-1/2 z-[70] -translate-x-1/2"
        >
          <div
            className="flex items-center gap-2 rounded-full border px-4 py-2 text-[13px] font-medium shadow-lg backdrop-blur-md"
            style={
              toast.tone === 'danger'
                ? { background: 'var(--tint-red)', borderColor: 'transparent', color: '#fff' }
                : {
                    background: 'var(--bg-elevated)',
                    borderColor: 'var(--line-strong)',
                    color: 'var(--label-primary)',
                  }
            }
          >
            {toast.tone !== 'danger' && (
              <span
                className="h-2 w-2 shrink-0 rounded-full"
                style={{
                  background: toast.tone === 'success' ? 'var(--tint-green)' : 'var(--tint-blue)',
                }}
              />
            )}
            <span>{toast.text}</span>
          </div>
        </div>
      )}
    </>
  );
}
