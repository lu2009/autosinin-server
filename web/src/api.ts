export interface HealthDto {
  ok: boolean;
  day: string;
  accounts: number;
  transportType: string;
}

export interface SignHealthDto {
  configured: boolean;
  url: string;
  healthy: boolean;
  detail: string;
}

export interface AccountDto {
  uin: string;
  tasksEnabled: boolean;
  nickname: string;
  enabled: boolean;
  qqVersion: string;
  updatedAt: number;
  online: boolean;
  doneCount: number;
  pendingCount: number;
  failedCount: number;
  totalCount: number;
  riskRestricted: boolean;
  /** 非空表示已熔断自动恢复，需要人工重新登录，内容是具体原因 */
  verifyReason: string;
  /** 当天随机在线窗口，例如 "09:12 ~ 15:30 (378m)" */
  dailyWindow?: string;
  /** OFFLINE_WINDOW / ONLINE_WAITING_RUN / ONLINE_ACTIVE */
  windowStage?: string;
  windowStartAt?: number;
  windowEndAt?: number;
  windowRunAt?: number;
  /** AUTO / MANUAL_ONLINE / MANUAL_OFFLINE */
  presenceMode?: string;
}

export interface TaskAllowlistDto {
  uin: string;
  allowed: string[];
  customized: boolean;
  defaultAllowed: string[];
  manualOnly: string[];
}

export interface TaskMetaDto {
  key: string;
  title: string;
  category: string;
  remoteTaskId?: number | null;
}

export interface LedgerEntryDto {
  uin: string;
  day: string;
  taskKey: string;
  state: 'DONE' | 'PENDING' | 'FAILED' | 'SKIPPED' | string;
  detail: string;
  attempts: number;
  updatedAt: number;
}

export interface StatusTaskDto {
  id: number;
  title: string;
  status: number;
  done: boolean;
  vipTask: boolean;
}

export interface TaskRunDto {
  id: number;
  uin: string;
  day: string;
  taskKey: string;
  ok: boolean;
  pending: boolean;
  detail: string;
  durationMs: number;
  createdAt: number;
}

export interface TaskExecutionResult {
  uin: string;
  taskKey: string;
  ok: boolean;
  skipped: boolean;
  pending: boolean;
  detail: string;
  durationMs: number;
}

export interface QrLoginStateDto {
  qrId: string;
  status: string;
  url: string;
  pngBase64: string;
  uin: string;
  error: string;
  updatedAt: number;
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(path, init);
  const text = await res.text();
  let data: unknown = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = text;
  }
  if (!res.ok) {
    const msg =
      typeof data === 'object' && data && 'error' in data
        ? String((data as { error: unknown }).error)
        : `HTTP ${res.status}`;
    throw new Error(msg);
  }
  return data as T;
}

export interface RunAcceptedDto {
  accepted: boolean;
  message: string;
}

export interface SchedulerDto {
  enabled: boolean;
  running: boolean;
  windowStart: string;
  windowEnd: string;
  lastRunAt: number;
  nextRunAt: number;
  lastSummary: string;
}

export const api = {
  health: () => request<HealthDto>('/health'),
  signHealth: () => request<SignHealthDto>('/api/sign/health'),
  tasks: () => request<TaskMetaDto[]>('/api/tasks'),
  accounts: () => request<AccountDto[]>('/api/accounts'),
  deleteAccount: (uin: string) =>
    request<{ deleted: boolean; uin: string }>(`/api/accounts/${encodeURIComponent(uin)}`, {
      method: 'DELETE',
    }),
  ledger: (uin: string) => request<LedgerEntryDto[]>(`/api/accounts/${encodeURIComponent(uin)}/ledger`),
  remoteStatus: (uin: string) => request<StatusTaskDto[]>(`/api/accounts/${encodeURIComponent(uin)}/status`),
  runs: (uin?: string, limit = 40) => {
    const params = new URLSearchParams({ limit: String(limit) });
    if (uin) params.set('uin', uin);
    return request<TaskRunDto[]>(`/api/runs?${params.toString()}`);
  },
  logs: (limit = 120) => request<string[]>(`/api/logs?limit=${limit}`),
  runTasks: (uin: string, tasks: string[] = [], force = false) =>
    request<RunAcceptedDto>(`/api/accounts/${encodeURIComponent(uin)}/run`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ tasks, force }),
    }),
  setTasksEnabled: (uin: string, enabled: boolean) =>
    request<{ ok: boolean; uin: string; tasksEnabled: boolean }>(
      `/api/accounts/${encodeURIComponent(uin)}/tasks-enabled`,
      {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ enabled }),
      },
    ),
  setPresence: (uin: string, action: 'online' | 'offline' | 'auto') =>
    request<{ uin: string; presenceMode: string; online: boolean; message: string }>(
      `/api/accounts/${encodeURIComponent(uin)}/${action === 'auto' ? 'window-mode/auto' : action}`,
      { method: 'POST' },
    ),
  taskAllowlist: (uin: string) =>
    request<TaskAllowlistDto>(`/api/accounts/${encodeURIComponent(uin)}/task-allowlist`),
  setTaskAllowlist: (uin: string, allowed: string[]) =>
    request<TaskAllowlistDto>(`/api/accounts/${encodeURIComponent(uin)}/task-allowlist`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ allowed }),
    }),
  reconcile: (uin: string) =>
    request<TaskExecutionResult[]>(`/api/accounts/${encodeURIComponent(uin)}/reconcile`, {
      method: 'POST',
    }),
  startQrLogin: () => request<QrLoginStateDto>('/api/accounts/qr/start', { method: 'POST' }),
  startAndroidLogin: (uin: string, password: string) =>
    request<QrLoginStateDto>('/api/accounts/android/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ uin, password }),
    }),
  submitAndroidVerify: (loginId: string, code: string) =>
    request<{ ok: boolean }>('/api/accounts/android/verify', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ loginId, code }),
    }),
  pollLoginState: (loginId: string) =>
    request<QrLoginStateDto>(`/api/accounts/qr/${encodeURIComponent(loginId)}`),
  scheduler: () => request<SchedulerDto>('/api/scheduler'),
  setSchedule: (windowStart: string, windowEnd: string) =>
    request<SchedulerDto>('/api/scheduler/config', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ windowStart, windowEnd }),
    }),
};

export function qqAvatarUrl(uin: string, size = 100): string {
  return `https://q1.qlogo.cn/g?b=qq&nk=${encodeURIComponent(uin)}&s=${size}`;
}
