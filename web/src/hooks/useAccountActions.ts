import { useCallback, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { api } from '../api';
import { queryKeys } from '../lib/queryKeys';
import { useToast } from './useToast';

export interface ConfirmDialogRequest {
  title: string;
  description: string;
  confirmText?: string;
  danger?: boolean;
  onConfirm: () => void | Promise<void>;
}

export function useAccountActions({
  selectedUin,
  onRequestConfirm,
  onScheduleSaved,
}: {
  selectedUin: string | null;
  onRequestConfirm: (req: ConfirmDialogRequest) => void;
  onScheduleSaved: () => Promise<unknown>;
}) {
  const queryClient = useQueryClient();
  const showToast = useToast();
  const [runningKey, setRunningKey] = useState<string | null>(null);
  const [reconciling, setReconciling] = useState(false);

  const refreshAccountData = useCallback(
    async (uin: string) => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.accounts }),
        queryClient.invalidateQueries({ queryKey: queryKeys.ledger(uin) }),
        queryClient.invalidateQueries({ queryKey: queryKeys.runs(uin) }),
        queryClient.invalidateQueries({ queryKey: queryKeys.logs }),
      ]);
    },
    [queryClient],
  );

  const handleSaveSchedule = useCallback(
    async (start: string, end: string) => {
      await api.setSchedule(start, end);
      await onScheduleSaved();
      showToast(`自动运行窗口已更新为 ${start} – ${end}`, 'success');
    },
    [onScheduleSaved, showToast],
  );

  const handleRunAccount = useCallback(
    async (uin: string) => {
      try {
        const res = await api.runTasks(uin, [], false);
        showToast(`${uin}: ${res.message}`, 'success');
        await refreshAccountData(uin);
      } catch (err) {
        showToast(err instanceof Error ? err.message : '执行失败', 'error');
      }
    },
    [refreshAccountData, showToast],
  );

  const handleRunAll = useCallback(
    async (force: boolean) => {
      if (!selectedUin) return;
      setRunningKey('__all__');
      try {
        const res = await api.runTasks(selectedUin, [], force);
        showToast(res.message, 'success');
        await refreshAccountData(selectedUin);
      } catch (err) {
        showToast(err instanceof Error ? err.message : '执行失败', 'error');
      } finally {
        setRunningKey(null);
      }
    },
    [selectedUin, refreshAccountData, showToast],
  );

  const handleRunSingle = useCallback(
    async (taskKey: string) => {
      if (!selectedUin) return;
      setRunningKey(taskKey);
      try {
        const res = await api.runTasks(selectedUin, [taskKey], true);
        showToast(res.message, 'success');
        await refreshAccountData(selectedUin);
      } catch (err) {
        showToast(err instanceof Error ? err.message : '执行失败', 'error');
      } finally {
        setRunningKey(null);
      }
    },
    [selectedUin, refreshAccountData, showToast],
  );

  const handleReconcile = useCallback(async () => {
    if (!selectedUin) return;
    setReconciling(true);
    try {
      const promoted = await api.reconcile(selectedUin);
      showToast(`远端对账完成，转正 ${promoted.length} 项`, 'success');
      await Promise.all([
        refreshAccountData(selectedUin),
        queryClient.invalidateQueries({ queryKey: queryKeys.remoteStatus(selectedUin) }),
      ]);
    } catch (err) {
      showToast(err instanceof Error ? err.message : '对账失败', 'error');
    } finally {
      setReconciling(false);
    }
  }, [selectedUin, refreshAccountData, queryClient, showToast]);

  const handleToggleTasks = useCallback(
    async (uin: string, enabled: boolean) => {
      try {
        await api.setTasksEnabled(uin, enabled);
        showToast(enabled ? '已开启每日任务' : '已暂停每日任务', 'success');
        await queryClient.invalidateQueries({ queryKey: queryKeys.accounts });
      } catch (err) {
        showToast(err instanceof Error ? err.message : '切换失败', 'error');
      }
    },
    [queryClient, showToast],
  );

  const handlePresence = useCallback(
    async (uin: string, action: 'online' | 'offline' | 'auto') => {
      try {
        const res = await api.setPresence(uin, action);
        showToast(res.message, 'success');
        await refreshAccountData(uin);
      } catch (err) {
        showToast(err instanceof Error ? err.message : '切换在线状态失败', 'error');
      }
    },
    [refreshAccountData, showToast],
  );

  const handleToggleAllow = useCallback(
    async (_taskKey: string, enabled: boolean, nextAllowed: string[]) => {
      if (!selectedUin) return;
      try {
        await api.setTaskAllowlist(selectedUin, nextAllowed);
        await Promise.all([
          queryClient.invalidateQueries({ queryKey: queryKeys.allowlist(selectedUin) }),
          queryClient.invalidateQueries({ queryKey: queryKeys.accounts }),
        ]);
        showToast(enabled ? '已加入每日计划' : '已从每日计划移除', 'success');
      } catch (err) {
        showToast(err instanceof Error ? err.message : '保存失败', 'error');
      }
    },
    [selectedUin, queryClient, showToast],
  );

  const handleDelete = useCallback(
    (uin: string) => {
      onRequestConfirm({
        title: `移除账号 ${uin}`,
        description: '移除后将停止该账号的定时任务与宠物托管，本地会话文件也将失效。',
        confirmText: '确认移除',
        danger: true,
        onConfirm: async () => {
          try {
            await api.deleteAccount(uin);
            showToast(`已移除账号 ${uin}`, 'success');
            await queryClient.invalidateQueries({ queryKey: queryKeys.accounts });
          } catch (err) {
            showToast(err instanceof Error ? err.message : '删除失败', 'error');
          }
        },
      });
    },
    [onRequestConfirm, queryClient, showToast],
  );

  return {
    runningKey,
    reconciling,
    handleSaveSchedule,
    handleRunAccount,
    handleRunAll,
    handleRunSingle,
    handleReconcile,
    handleToggleTasks,
    handlePresence,
    handleToggleAllow,
    handleDelete,
  };
}
