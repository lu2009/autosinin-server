import { patchJson, postJson, putJson, request } from './client';
import type {
  AccountDto,
  HealthDto,
  LedgerEntryDto,
  QrLoginStateDto,
  RunAcceptedDto,
  SchedulerDto,
  SignHealthDto,
  StatusTaskDto,
  TaskAllowlistDto,
  TaskExecutionResult,
  TaskMetaDto,
  TaskRunDto,
} from './accountTypes';

const accountPath = (uin: string, suffix = '') =>
  `/api/accounts/${encodeURIComponent(uin)}${suffix}`;

export const accountsApi = {
  health: () => request<HealthDto>('/health'),
  signHealth: () => request<SignHealthDto>('/api/sign/health'),
  tasks: () => request<TaskMetaDto[]>('/api/tasks'),
  accounts: () => request<AccountDto[]>('/api/accounts'),
  deleteAccount: (uin: string) =>
    request<{ deleted: boolean; uin: string }>(accountPath(uin), { method: 'DELETE' }),
  ledger: (uin: string) => request<LedgerEntryDto[]>(accountPath(uin, '/ledger')),
  remoteStatus: (uin: string) => request<StatusTaskDto[]>(accountPath(uin, '/status')),
  runs: (uin?: string, limit = 40) => {
    const params = new URLSearchParams({ limit: String(limit) });
    if (uin) params.set('uin', uin);
    return request<TaskRunDto[]>(`/api/runs?${params.toString()}`);
  },
  logs: (limit = 120) => request<string[]>(`/api/logs?limit=${limit}`),
  runTasks: (uin: string, tasks: string[] = [], force = false) =>
    postJson<RunAcceptedDto>(accountPath(uin, '/run'), { tasks, force }),
  setTasksEnabled: (uin: string, enabled: boolean) =>
    patchJson<{ ok: boolean; uin: string; tasksEnabled: boolean }>(
      accountPath(uin, '/tasks-enabled'),
      { enabled },
    ),
  setPresence: (uin: string, action: 'online' | 'offline' | 'auto') =>
    postJson<{ uin: string; presenceMode: string; online: boolean; message: string }>(
      accountPath(uin, `/${action === 'auto' ? 'window-mode/auto' : action}`),
    ),
  taskAllowlist: (uin: string) =>
    request<TaskAllowlistDto>(accountPath(uin, '/task-allowlist')),
  setTaskAllowlist: (uin: string, allowed: string[]) =>
    putJson<TaskAllowlistDto>(accountPath(uin, '/task-allowlist'), { allowed }),
  reconcile: (uin: string) =>
    postJson<TaskExecutionResult[]>(accountPath(uin, '/reconcile')),
  startAndroidLogin: (uin: string, password: string) =>
    postJson<QrLoginStateDto>('/api/accounts/android/login', { uin, password }),
  submitAndroidVerify: (loginId: string, code: string) =>
    postJson<{ ok: boolean }>('/api/accounts/android/verify', { loginId, code }),
  pollLoginState: (loginId: string) =>
    request<QrLoginStateDto>(`/api/accounts/qr/${encodeURIComponent(loginId)}`),
  scheduler: () => request<SchedulerDto>('/api/scheduler'),
  setSchedule: (windowStart: string, windowEnd: string) =>
    postJson<SchedulerDto>('/api/scheduler/config', { windowStart, windowEnd }),
  testNotify: (url = '', title = '', text = '') =>
    postJson<{ ok: boolean; message: string }>('/api/notify/test', { url, title, text }),
};
