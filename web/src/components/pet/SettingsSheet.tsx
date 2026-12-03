import { useEffect, useMemo, useRef, useState } from 'react';
import { Power, Search, X } from 'lucide-react';
import { PetConfigDto, PetOverviewDto } from '../../api';
import { Button } from '../ui/Button';
import { ConfirmDialog } from '../ui/ConfirmDialog';
import { FriendListSheet, type FriendListKind } from './FriendListSheet';
import { PetSheet } from './PetPrimitives';
import { buildCareerOptions } from './petUtils';
import {
  GROUPS,
  buildSettingsItems,
  type RiskConfirmState,
  type SettingItemDef,
} from './settingsSchema';

export function SettingsSheet({
  pet,
  onClose,
  onSave,
  saving,
  onRun,
  running,
  onPause,
  saveError,
  initialGroup,
  onInitialGroupConsumed,
  onOpenSpark,
  onOpenPk,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  onSave: (cfg: PetConfigDto) => void;
  saving: boolean;
  onRun: () => void;
  running: boolean;
  onPause: (minutes: number) => void;
  saveError?: string;
  initialGroup?: string | null;
  onInitialGroupConsumed?: () => void;
  onOpenSpark?: () => void;
  onOpenPk?: () => void;
}) {
  const [draft, setDraft] = useState<PetConfigDto>({ ...pet.config });
  const [searchTerm, setSearchTerm] = useState('');
  const [highlightedGroup, setHighlightedGroup] = useState<string | null>(null);
  const groupRefs = useRef<Record<string, HTMLElement | null>>({});
  const [riskConfirm, setRiskConfirm] = useState<RiskConfirmState | null>(null);
  const [friendListModal, setFriendListModal] = useState<FriendListKind | null>(null);
  const draftRef = useRef(draft);
  draftRef.current = draft;

  useEffect(() => {
    setDraft({ ...pet.config });
  }, [pet.config]);

  const highlightTimerRef = useRef<number | null>(null);
  const consumedRef = useRef(onInitialGroupConsumed);
  consumedRef.current = onInitialGroupConsumed;

  useEffect(() => {
    return () => {
      if (highlightTimerRef.current) window.clearTimeout(highlightTimerRef.current);
    };
  }, []);

  useEffect(() => {
    if (!initialGroup) return;
    const target = initialGroup;
    setSearchTerm('');
    setHighlightedGroup(target);
    const scrollTimer = window.setTimeout(() => {
      groupRefs.current[target]?.scrollIntoView({ behavior: 'smooth', block: 'start' });
      consumedRef.current?.();
    }, 60);
    if (highlightTimerRef.current) window.clearTimeout(highlightTimerRef.current);
    highlightTimerRef.current = window.setTimeout(() => {
      setHighlightedGroup((cur) => (cur === target ? null : cur));
    }, 2000);
    return () => {
      window.clearTimeout(scrollTimer);
    };
  }, [initialGroup]);

  const commit = (updater: (prev: PetConfigDto) => PetConfigDto) => {
    const next = updater(draftRef.current);
    draftRef.current = next;
    setDraft(next);
    onSave(next);
  };

  const set = <K extends keyof PetConfigDto>(key: K, value: PetConfigDto[K]) => {
    commit((d) => ({ ...d, [key]: value }));
  };

  const careerOptions = useMemo(
    () => buildCareerOptions(pet.catalog),
    [pet.catalog],
  );

  const items = useMemo<SettingItemDef[]>(
    () =>
      buildSettingsItems({
        pet,
        careerOptions,
        commit,
        set,
        onPause,
        setRiskConfirm,
        setFriendListModal,
        onOpenSpark,
        onOpenPk,
      }),
    [pet, careerOptions, onOpenSpark, onOpenPk],
  );

  const query = searchTerm.trim().toLowerCase();
  const groupedVisible = useMemo(() => {
    const result: { group: string; rows: SettingItemDef[] }[] = [];
    for (const group of GROUPS) {
      const rows = items.filter((item) => {
        if (item.group !== group) return false;
        if (!query && item.visible && !item.visible(draft)) return false;
        if (query) {
          const hay = `${item.group} ${item.searchText}`.toLowerCase();
          return hay.includes(query);
        }
        return true;
      });
      if (rows.length > 0) result.push({ group, rows });
    }
    return result;
  }, [items, draft, query]);

  return (
    <>
      <PetSheet
        title="托管设置"
        subtitle={saving ? '正在同步到服务端…' : '更改立即自动生效'}
        onClose={onClose}
      >
        {/* Item-Level Search Bar with Pinyin Initials & Clear Button */}
        <div className="border-b border-[var(--line-subtle)] px-5 py-2.5">
          <label className="flex h-9 items-center gap-2 rounded-[10px] bg-[var(--bg-sunken)] px-3 text-[var(--label-tertiary)]">
            <Search className="h-4 w-4 shrink-0" />
            <input
              value={searchTerm}
              onChange={(e) => setSearchTerm(e.target.value)}
              placeholder="搜单条设置（如 夜间 / yj / 召回 / zh / 火花 / hh / PK）…"
              className="w-full border-0 bg-transparent text-[14px] text-[var(--label-primary)] outline-none placeholder:text-[var(--label-tertiary)]"
            />
            {searchTerm && (
              <button
                type="button"
                onClick={() => setSearchTerm('')}
                className="grid h-5 w-5 shrink-0 place-items-center rounded-full bg-[var(--bg-surface)] text-[var(--label-secondary)] hover:text-[var(--label-primary)]"
                aria-label="清空搜索"
              >
                <X className="h-3 w-3" />
              </button>
            )}
          </label>
        </div>

        <div className="aev-scroll flex-1 overflow-y-auto px-5 pb-6">
          {saveError && (
            <div className="mt-3 rounded-[12px] bg-[var(--tint-red-soft)] px-3.5 py-2.5 text-[12px] font-medium text-[var(--tint-red-text)]">
              同步失败：{saveError}
            </div>
          )}

          {groupedVisible.length === 0 ? (
            <div className="py-12 text-center text-[13px] text-[var(--label-tertiary)]">
              没有找到与「{searchTerm}」相关的设置项
            </div>
          ) : (
            groupedVisible.map(({ group, rows }) => (
              <section
                key={group}
                ref={(el) => {
                  groupRefs.current[group] = el;
                }}
                className="pt-5 scroll-mt-3"
              >
                <div className="aev-section-label px-1 pb-2">{group}</div>
                <div
                  className={`ui-surface divide-y divide-[var(--line-subtle)] overflow-hidden transition-shadow duration-300 ${
                    highlightedGroup === group ? 'ring-2 ring-[var(--tint-blue)]' : ''
                  }`}
                >
                  {rows.map((item) => (
                    <div key={item.id}>{item.render(draft)}</div>
                  ))}
                </div>
              </section>
            ))
          )}
        </div>

        <div className="flex items-center justify-between gap-3 border-t border-[var(--line-subtle)] bg-[var(--bg-elevated)] px-5 py-3.5">
          <span className="text-[12px] text-[var(--label-secondary)]">
            {saving ? '正在保存…' : '关闭总开关时子参数会自动折叠'}
          </span>
          <Button
            variant="secondary"
            size="sm"
            loading={running}
            icon={<Power className="h-3.5 w-3.5" />}
            onClick={onRun}
          >
            立即巡检
          </Button>
        </div>
      </PetSheet>

      <ConfirmDialog
        open={riskConfirm !== null}
        title={riskConfirm?.title ?? ''}
        description={riskConfirm?.description ?? ''}
        confirmText="确认开启"
        danger
        onCancel={() => setRiskConfirm(null)}
        onConfirm={() => riskConfirm?.onConfirm()}
      />

      {friendListModal !== null && (
        <FriendListSheet
          pet={pet}
          which={friendListModal}
          initialMode={
            friendListModal === 'hire'
              ? draft.hireListMode === 'bl'
                ? 'bl'
                : 'wl'
              : draft.friendListMode === 'wl'
                ? 'wl'
                : 'bl'
          }
          initialList={
            (friendListModal === 'hire' ? draft.hireList : draft.friendList) ?? []
          }
          onClose={() => setFriendListModal(null)}
          onSave={(list, mode) => {
            if (friendListModal === 'hire') {
              commit((d) => ({ ...d, hireList: list, hireListMode: mode }));
            } else {
              commit((d) => ({ ...d, friendList: list, friendListMode: mode }));
            }
          }}
        />
      )}
    </>
  );
}
