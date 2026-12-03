export interface RuntimeMetricsDto {
  uptimeMs: number;
  heapUsedMb: number;
  heapMaxMb: number;
  nonHeapUsedMb: number;
  activeThreads: number;
  totalAccounts: number;
  onlineAccounts: number;
  dbSizeKb: number;
  walSizeKb: number;
  petConfigCacheSize: number;
  petStateCacheSize: number;
  petAdSweepCacheSize: number;
  petAdSweepRunningCount: number;
}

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

const API_TOKEN_STORAGE_KEY = 'autosinin-api-token';

function readApiToken(): string {
  try {
    const params = new URLSearchParams(window.location.search);
    const fromUrl = params.get('token')?.trim();
    if (fromUrl) {
      localStorage.setItem(API_TOKEN_STORAGE_KEY, fromUrl);
      params.delete('token');
      const qs = params.toString();
      const nextUrl = qs ? `${window.location.pathname}?${qs}` : window.location.pathname;
      window.history.replaceState(null, '', nextUrl);
      return fromUrl;
    }
    return localStorage.getItem(API_TOKEN_STORAGE_KEY)?.trim() ?? '';
  } catch {
    return '';
  }
}

function authHeaders(existing?: HeadersInit): Headers {
  const headers = new Headers(existing);
  const token = readApiToken();
  if (token && !headers.has('Authorization')) {
    headers.set('Authorization', `Bearer ${token}`);
  }
  return headers;
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(path, { ...init, headers: authHeaders(init?.headers) });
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


export type PetGoal = 'GOLD' | 'POINTS' | 'ATTR';

export interface PetScheduleStepDto {
  id: string;
  kind: 'study' | 'work' | 'adventure' | string;
  sub?: number;
  goal: 'count' | 'minutes' | 'forever' | string;
  n: number;
  enabled: boolean;
  career: number;
  careerName?: string;
  attr: string;
  dur: number;
  groupName: string;
  itemName: string;
}

export interface PetScheduleRuleDto {
  id: string;
  cond: 'gold_below' | 'study_fee_unaffordable' | 'stamina_below' | 'clean_below' | 'step_unavailable' | 'pay_tired' | string;
  value: number;
  then: 'pause' | 'adventure' | 'work' | 'study' | 'care' | 'skip_step' | string;
}

export interface PetScheduleDto {
  enabled: boolean;
  wrap: 'loop' | 'stop' | string;
  steps: PetScheduleStepDto[];
  rules: PetScheduleRuleDto[];
}

export interface PetAlertDto {
  id: string;
  level: string;
  text: string;
  atMs: number;
  incident: string;
}

export interface PetSparkSnapshotDto {
  uin: string;
  nick: string;
  stage: string;
  days: number;
  gapDays: number;
  pokedToday: boolean;
  text: string;
  atMs: number;
}

export interface PetRewardSampleDto {
  count: number;
  gold: number;
  points: number;
  attr: number;
}

export interface PetRewardPointDto {
  key: string;
  count: number;
  goldAvg: number;
  pointsAvg: number;
  atMs: number;
}

export interface PetSparkDayDto {
  day: string;
  roster: number;
  poked: number;
  atRisk: number;
  misses: number;
}

export interface PetFriendRefDto {
  uin: string;
  nick: string;
  petId: string;
  remark: string;
  group: string;
}

export interface PetSparkFriendHistoryDto {
  day: string;
  uin: string;
  nick: string;
  stage: string;
  days: number;
  gapDays: number;
  pokedToday: boolean;
  atRisk: boolean;
}

export interface PetPkRecordDto {
  uin: string;
  name: string;
  won: boolean | null;
  power: number;
  atMs: number;
  title: string;
  rewards: Record<string, number>;
}

export interface PetDayReportDto {
  day: string;
  study: number;
  work: number;
  adventure: number;
  pk: number;
  pkWin: number;
  pkLoss: number;
  pkWinRate: number;
  studyMinutes: number;
  workMinutes: number;
  adventureMinutes: number;
  fatigueMinutes: number;
  goldStart: number;
  goldEnd: number;
  goldDelta: number;
  rewards: Record<string, number>;
  hires: number;
  friendCare: number;
  oneClick: number;
  coinBags: number;
  sparks: number;
  recalls: number;
  errors: number;
  summary: string;
}

export interface PetConfigDto {
  enabled: boolean;
  careEnabled: boolean;
  feedFull: boolean;
  autoBuyFood: boolean;
  autoBuyBath: boolean;
  feedThreshold: number;
  cleanThreshold: number;
  careTarget: number;
  foodRestock: number;
  bathRestock: number;
  soapPrice: number;
  biscuitPrice: number;
  maxCareActionsPerCycle: number;
  workEnabled: boolean;
  studyEnabled: boolean;
  adventureEnabled: boolean;
  advMode: string;
  goal: PetGoal;
  studyAttr: string;
  balancedStudy: boolean;
  preferCareerType: number;
  preferAdventureName: string;
  schedule: PetScheduleDto;
  careerProbeLimit: number;
  maxWorkPerDay: number;
  maxStudyPerDay: number;
  maxAdventurePerDay: number;
  usePlanner: boolean;
  pageRulesGate: boolean;
  useTaskItems: boolean;
  workItemEnabled: boolean;
  studyItemEnabled: boolean;
  progressOn: boolean;
  settleViewOn: boolean;
  learnRewardsOn: boolean;
  attrReadOn: boolean;
  expReadOn: boolean;
  dailyReportOn: boolean;
  encourageEnabled: boolean;
  encourageTimes: number;
  studyBrake: string;
  settleGraceSeconds: number;
  recallAtProgress: number;
  recallEnabled: boolean;
  recallExternalOn: boolean;
  recallMode: string;
  settleClaimOn: boolean;
  autoHireFriend: boolean;
  hireMaxPerDay: number;
  hireProbeLimit: number;
  hireListMode: string;
  hireList: string[];
  windowWrapUpMinutes: number;
  weatherGuard: boolean;
  reserveGold: number;
  dailySpendCapGold: number;
  attrLossBudget: number;
  adventureEvGoldHint: number;
  allowPaidActions: boolean;
  friendEnabled: boolean;
  friendListMode: string;
  friendList: string[];
  friendCareEnabled: boolean;
  friendCareMaxPerDay: number;
  friendCareFloor: number;
  friendOneClickEnabled: boolean;
  friendOneClickMaxPerDay: number;
  feedPushEnabled: boolean;
  sparkEnabled: boolean;
  sparkPerRound: number;
  sparkMaxPerDay: number;
  sparkReturnEnabled: boolean;
  sparkTonightAtMin: number;
  sparkRemindOn: boolean;
  sparkTonightOn: boolean;
  patSparkOnly: boolean;
  sparkBlacklist: string[];
  sparkListMode: string;
  taskGapSeconds: number;
  hiredPollEnabled: boolean;
  hireAlertOn: boolean;
  friendRosterRefreshMinutes: number;
  pkEnabled: boolean;
  pkMaxPerDay: number;
  pkMarginPct: number;
  pkChancePercent: number;
  pkBlacklistOnLoss: boolean;
  nightPauseEnabled: boolean;
  nightStartMin: number;
  nightEndMin: number;
  payTiredMinutes: number;
  shortAdvGapSeconds: number;
  notifyWebhookEnabled: boolean;
  notifyWebhookUrl: string;
  friendIntervalMinutes: number;
  friendMaxPerCycle: number;
  friendVisit: boolean;
  friendPoke: boolean;
  friendPat: boolean;
  coinBagEnabled: boolean;
  adGiftOn?: boolean;
  adCoinOn?: boolean;
  adSweepMax?: number;
  coinBagMaxPerDay: number;
  coinBagEveryMin: number;
  likeBackEnabled: boolean;
  mailEnabled: boolean;
  checkinEnabled: boolean;
  dailyItemEnabled: boolean;
  vipGiftEnabled: boolean;
  diaryLikeEnabled: boolean;
  diaryLikeTailDays: number;
  minActionDelayMs: number;
  maxActionDelayMs: number;
  idleRecheckSeconds: number;
}

export interface PetPendingDto {
  storyId: string;
  kind: string;
  kindCn: string;
  name: string;
  dispatchedAtMs: number;
  expectedEndAtMs: number;
  durationSec: number;
  external: boolean;
  narrative: string;
  hired: boolean;
  encouraged: boolean;
  employerSide?: boolean;
  expectedGain?: number;
  stepId?: string;
  weatherCheckDone?: boolean;
}

export interface PetLedgerRowDto {
  storyId: string;
  kind: string;
  startMs: number;
  durationSec: number;
  stepId: string;
  stepRound: number;
  rejected: boolean;
  reconciled: boolean;
  rewards: Record<string, number>;
}

export interface PetDryRunDto {
  kind: string;
  reason: string;
  optionName: string;
  careerType: number;
  costGold: number;
  fatigueMinutes: number;
  penalizedCount: number;
}

export interface PetActionResponseDto {
  ok: boolean;
  message: string;
}

export interface PetSchedulerDto {
  enabled: boolean;
  running: boolean;
  accountsInFlight: number;
  lastCycleUin: string;
  lastCycleAtMs: number;
  lastCycleDetail: string;
}

export interface PetTimelineEventDto {
  atMs: number;
  kind: string;
  name: string;
  seconds: number;
  note: string;
}

export interface PetCatalogEntryDto {
  name: string;
  sub: number;
  career: number;
  careerName?: string;
  attr: string;
  durationMin: number;
  durationSec: number;
  fee: number;
  canDo: boolean;
}

export interface PetCareerRefDto {
  career: number;
  name: string;
}

export interface PetCatalogSnapshotDto {
  atMs: number;
  careers?: PetCareerRefDto[];
  courses: PetCatalogEntryDto[];
  jobs: PetCatalogEntryDto[];
  adventures: PetCatalogEntryDto[];
}

export interface PetAdSweepProgressDto {
  running: boolean;
  scanned: number;
  total: number;
  done: number;
  ok: number;
  refused: number;
  failed: number;
  skippedDone: number;
  pending: number;
  scanAt: number;
  current: string;
  stop: string;
  startedAt: number;
  endedAt: number;
}

export interface PetOverviewDto {
  uin: string;
  nickname: string;
  enabled: boolean;
  petId: string;
  petName: string;
  day: string;
  feel: number;
  hunger: number;
  clean: number;
  total: number;
  gold: number;
  strength: number;
  intel: number;
  charm: number;
  todayWork: number;
  todayStudy: number;
  todayAdventure: number;
  minutes: Record<string, number>;
  timeline: PetTimelineEventDto[];
  report: PetDayReportDto;
  yesterday: PetDayReportDto | null;
  reports: PetDayReportDto[];
  scheduleCursor: number;
  scheduleRound: number;
  scheduleFinished: boolean;
  scheduleStepCount: Record<string, number>;
  scheduleStepMinutes: Record<string, number>;
  pkExcludedUins: string[];
  pkHistory: PetPkRecordDto[];
  alerts: PetAlertDto[];
  sparkRoster: PetSparkSnapshotDto[];
  sparkRosterAtMs: number;
  sparkPokedToday: string[];
  sparkHistory: PetSparkDayDto[];
  sparkFriendHistory: PetSparkFriendHistoryDto[];
  learned: Record<string, PetRewardSampleDto>;
  pausedUntilMs: number;
  pauseReason: string;
  friendRosterCount: number;
  friendRosterAtMs: number;
  rewardHistory: PetRewardPointDto[];
  advCapObserved: number;
  advEvLive: number;
  goldStart: number;
  goldDelta?: number;
  goldCurve?: { atMs: number; gold: number }[];
  expToday: number;
  expCap: number;
  fatigueMinutes: number;
  counters: Record<string, number>;
  rewards: Record<string, number>;
  pending: PetPendingDto | null;
  nextWakeAtMs: number;
  lastCycleAtMs: number;
  lastAction: string;
  lastOutcome: string;
  lastError: string;
  online: boolean;
  windowStage: string;
  dailyWindow: string;
  windowEndAtMs: number;
  config: PetConfigDto;
  catalog?: PetCatalogSnapshotDto;
  scheduler: PetSchedulerDto;
  ledger?: PetLedgerRowDto[];
  hireBonusCaps?: Record<string, number>;
  fatigueTextSubs?: Record<string, string>;
  sparkBackoffUntilMs?: number;
  patToday?: string[];
  feedBanUntilMs?: number;
  bathBanUntilMs?: number;
  catalogCacheDay?: number;
  netStaleAtMs?: number;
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


const petOverviewCache = new Map<string, { etag: string; data: PetOverviewDto }>();

async function fetchPetOverviewConditional(uin: string): Promise<PetOverviewDto> {
  const path = `/api/accounts/${encodeURIComponent(uin)}/pet`;
  const cached = petOverviewCache.get(uin);
  const headers = authHeaders();
  if (cached?.etag) {
    headers.set('If-None-Match', cached.etag);
  }
  const res = await fetch(path, { headers, cache: 'no-store' });
  if (res.status === 304 && cached) {
    return cached.data;
  }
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
  const dto = data as PetOverviewDto;
  const etag = res.headers.get('ETag');
  if (etag) {
    if (petOverviewCache.size >= 32 && !petOverviewCache.has(uin)) {
      const oldest = petOverviewCache.keys().next().value;
      if (oldest !== undefined) petOverviewCache.delete(oldest);
    }
    petOverviewCache.set(uin, { etag, data: dto });
  }
  return dto;
}

export const api = {
  health: () => request<HealthDto>('/health'),
  runtimeMetrics: () => request<RuntimeMetricsDto>('/api/metrics/runtime'),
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
  petOverview: (uin: string) => fetchPetOverviewConditional(uin),
  petRun: (uin: string) =>
    request<RunAcceptedDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/run`, {
      method: 'POST',
    }),
  petRecall: (uin: string) =>
    request<PetOverviewDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/recall`, {
      method: 'POST',
    }),
  petPk: (uin: string) =>
    request<PetOverviewDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/pk`, {
      method: 'POST',
    }),
  petDismissAlert: (uin: string, id: string) =>
    request<PetOverviewDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/alerts/dismiss`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ id }),
    }),
  petSaveFriendMeta: (uin: string, friends: { uin: string; nick?: string; petId?: string; remark: string; group: string }[]) =>
    request<PetFriendRefDto[]>(`/api/accounts/${encodeURIComponent(uin)}/pet/friends/meta`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ friends }),
    }),
  petRefreshCatalog: (uin: string) =>
    request<PetCatalogSnapshotDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/catalog/refresh`, {
      method: 'POST',
    }),
  petPause: (uin: string, minutes: number, reason = '') =>
    request<PetOverviewDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/pause`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ minutes, reason }),
    }),
  petFriends: (uin: string, refresh = false) =>
    request<PetFriendRefDto[]>(`/api/accounts/${encodeURIComponent(uin)}/pet/friends${refresh ? '?refresh=1' : ''}`),
  petPokeSparkBatch: (uin: string, uins: string[]) =>
    request<{ ok: boolean; count: number }>(`/api/accounts/${encodeURIComponent(uin)}/pet/spark/poke-batch`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ uins }),
    }),
  petPokeSpark: (uin: string, target: string) =>
    request<PetOverviewDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/spark/poke`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ uin: target }),
    }),
  petUnblockPk: (uin: string, target?: string) =>
    request<PetOverviewDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/pk/unblock`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(target ? { uin: target } : {}),
    }),
  petPlan: (uin: string) => request<PetDryRunDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/plan`),
  petCare: (uin: string) =>
    request<PetActionResponseDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/care`, { method: 'POST' }),
  petResetCare: (uin: string) =>
    request<PetOverviewDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/care/reset`, { method: 'POST' }),
  petResetSchedule: (uin: string) =>
    request<PetOverviewDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/schedule/reset`, { method: 'POST' }),
  petCancelHire: (uin: string, petId = '') =>
    request<PetActionResponseDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/hire/cancel`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(petId ? { petId } : {}),
    }),
  petSettle: (uin: string, force = false) =>
    request<PetActionResponseDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/settle`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ force }),
    }),
  petRefreshSparks: (uin: string) =>
    request<PetSparkSnapshotDto[]>(`/api/accounts/${encodeURIComponent(uin)}/pet/spark/refresh`, { method: 'POST' }),
  petClaimCoinBags: (uin: string) =>
    request<PetActionResponseDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/coinbag/claim`, { method: 'POST' }),
  petClaimMail: (uin: string) =>
    request<PetActionResponseDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/mail/claim`, { method: 'POST' }),
  petClaimAdGift: (uin: string) =>
    request<PetActionResponseDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/ad/gift`, { method: 'POST' }),
  petAdSweepStatus: (uin: string) =>
    request<PetAdSweepProgressDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/ad/sweep/status`),
  petAdSweepStart: (uin: string, opts?: { max?: number; kind?: 'work' | 'all' }) =>
    request<PetActionResponseDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/ad/sweep/start`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(opts ?? {}),
    }),
  petAdSweepStop: (uin: string) =>
    request<PetActionResponseDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/ad/sweep/stop`, { method: 'POST' }),
  petConfig: (uin: string) => request<PetConfigDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/config`),
  setPetConfig: (uin: string, config: PetConfigDto) =>
    request<PetConfigDto>(`/api/accounts/${encodeURIComponent(uin)}/pet/config`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(config),
    }),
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
