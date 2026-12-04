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
