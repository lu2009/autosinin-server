export type PetGoal = 'GOLD' | 'POINTS' | 'ATTR';
export type PetRankMode = 'OFF' | 'WORK_POINTS' | 'STUDY_CREDITS';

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
  cond:
    | 'gold_below'
    | 'study_fee_unaffordable'
    | 'stamina_below'
    | 'clean_below'
    | 'step_unavailable'
    | 'pay_tired'
    | string;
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
  rankMode?: PetRankMode;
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
