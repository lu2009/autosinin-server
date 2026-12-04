import { useMutation, useQueryClient } from '@tanstack/react-query';
import { api, type PetConfigDto, type PetOverviewDto, type PetScheduleDto } from '../../api';
import { queryKeys } from '../../lib/queryKeys';
import { useToast } from '../../hooks/useToast';

export type PetToastTone = 'info' | 'success' | 'danger';

export function usePetActions({
  uin,
  pet,
  onDirtyChange,
}: {
  uin: string;
  pet: PetOverviewDto | undefined;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const queryClient = useQueryClient();
  const pushToast = useToast();

  const showToast = (text: string, tone: PetToastTone = 'info') => {
    pushToast(text, tone === 'danger' ? 'error' : tone);
  };

  const petKey = queryKeys.pet(uin);

  const applyMutation = useMutation({
    mutationFn: (config: PetConfigDto) => api.setPetConfig(uin, config),
    onMutate: async (config) => {
      await queryClient.cancelQueries({ queryKey: petKey });
      const prev = queryClient.getQueryData<PetOverviewDto>(petKey);
      if (prev) queryClient.setQueryData(petKey, { ...prev, config });
      return { prev };
    },
    onSuccess: (saved) => {
      queryClient.setQueryData<PetOverviewDto>(petKey, (prev) =>
        prev ? { ...prev, config: saved } : prev,
      );
      onDirtyChange?.(false);
    },
    onError: (_err, _config, ctx) => {
      if (ctx?.prev) queryClient.setQueryData(petKey, ctx.prev);
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: petKey }),
  });

  const runMutation = useMutation({
    mutationFn: () => api.petRun(uin),
    onSuccess: (res) => {
      showToast(res.message || '已触发巡检', 'success');
      const before = queryClient.getQueryData<PetOverviewDto>(petKey)?.lastCycleAtMs ?? 0;
      void queryClient.invalidateQueries({ queryKey: petKey });
      const retry = (delay: number) => {
        window.setTimeout(async () => {
          const current = queryClient.getQueryData<PetOverviewDto>(petKey)?.lastCycleAtMs ?? 0;
          if (current === before) {
            await queryClient.invalidateQueries({ queryKey: petKey });
          }
        }, delay);
      };
      retry(1500);
      retry(4000);
    },
    onError: (err) => {
      showToast(`巡检失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    },
  });

  const recallMutation = useMutation({
    mutationFn: () => api.petRecall(uin),
    onSuccess: (updated) => {
      queryClient.setQueryData(petKey, updated);
      void queryClient.invalidateQueries({ queryKey: petKey });
      showToast('已发送召回指令', 'success');
    },
    onError: (err) => {
      showToast(`召回失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    },
  });

  const pkMutation = useMutation({
    mutationFn: () => api.petPk(uin),
    onSuccess: (updated) => {
      queryClient.setQueryData(petKey, updated);
      void queryClient.invalidateQueries({ queryKey: petKey });
      showToast('已触发 PK', 'success');
    },
    onError: (err) => {
      showToast(`PK 失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    },
  });

  const targetUin = pet?.uin ?? uin;
  const targetKey = queryKeys.pet(targetUin);

  const apply = (patch: Partial<PetConfigDto>) => {
    if (!pet) return;
    applyMutation.mutate({ ...pet.config, ...patch });
  };

  const saveSchedule = async (next: PetScheduleDto) => {
    if (!pet) return;
    await applyMutation.mutateAsync({ ...pet.config, schedule: next });
  };

  const refreshCatalog = async () => {
    await api.petRefreshCatalog(targetUin);
    await queryClient.invalidateQueries({ queryKey: targetKey });
  };

  const unblockPk = async (target?: string) => {
    await api.petUnblockPk(targetUin, target);
    await queryClient.invalidateQueries({ queryKey: targetKey });
  };

  const dismissAlert = async (id: string) => {
    try {
      const updated = await api.petDismissAlert(targetUin, id);
      queryClient.setQueryData(targetKey, updated);
      await queryClient.invalidateQueries({ queryKey: targetKey });
    } catch (err) {
      showToast(`关闭提醒失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    }
  };

  const claimMailFromAlert = async (alertId: string) => {
    try {
      const res = await api.petClaimMail(targetUin);
      showToast(res.message || '已触发领邮件', res.ok ? 'success' : 'info');
      await dismissAlert(alertId);
    } catch (err) {
      showToast(`领邮件失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    }
  };

  const resetSchedule = async () => {
    const updated = await api.petResetSchedule(targetUin);
    queryClient.setQueryData(targetKey, updated);
    await queryClient.invalidateQueries({ queryKey: targetKey });
    showToast('已重置排班游标', 'success');
  };

  const refreshSparks = async () => {
    try {
      const list = await api.petRefreshSparks(targetUin);
      await queryClient.invalidateQueries({ queryKey: targetKey });
      showToast(`已刷新火花名单（${list.length} 人）`, 'success');
    } catch (err) {
      showToast(`刷新火花失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    }
  };

  const pokeSpark = async (target: string) => {
    try {
      await api.petPokeSpark(targetUin, target);
      await queryClient.invalidateQueries({ queryKey: targetKey });
      showToast('已补踩火花', 'success');
    } catch (err) {
      showToast(`补踩失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    }
  };

  const pausePet = async (minutes: number) => {
    try {
      await api.petPause(targetUin, minutes, minutes === 0 ? '' : '手动暂停');
      await queryClient.invalidateQueries({ queryKey: targetKey });
      showToast(minutes === 0 ? '已恢复托管' : `已暂停 ${minutes} 分钟`, 'success');
    } catch (err) {
      showToast(`操作失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    }
  };

  const pokeSparkMany = async (uins: string[]) => {
    if (uins.length === 0) return;
    try {
      const res = await api.petPokeSparkBatch(targetUin, uins);
      await queryClient.invalidateQueries({ queryKey: targetKey });
      showToast(`已批量补踩 ${res.count} 位好友`, 'success');
    } catch (err) {
      showToast(`批量补踩失败：${err instanceof Error ? err.message : String(err)}`, 'danger');
    }
  };

  const toggleSparkBlacklist = (friendUin: string, blocked: boolean) => {
    if (!pet) return;
    const list = pet.config.sparkBlacklist ?? [];
    apply({
      sparkBlacklist: blocked
        ? [...new Set([...list, friendUin])]
        : list.filter((u) => u !== friendUin),
    });
  };

  const setSparkBlacklist = (list: string[]) => {
    apply({
      sparkBlacklist: [...new Set(list.map((x) => x.trim()).filter(Boolean))].slice(0, 500),
    });
  };

  return {
    applyMutation,
    runMutation,
    recallMutation,
    pkMutation,
    apply,
    saveSchedule,
    refreshCatalog,
    unblockPk,
    dismissAlert,
    claimMailFromAlert,
    resetSchedule,
    refreshSparks,
    pokeSpark,
    pausePet,
    pokeSparkMany,
    toggleSparkBlacklist,
    setSparkBlacklist,
  };
}
