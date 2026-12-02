import { BookOpen, Briefcase, Compass, Heart, Sparkles } from 'lucide-react';
import { PetAlertDto, PetCatalogSnapshotDto, PetConfigDto, PetScheduleRuleDto, PetScheduleStepDto, PetTimelineEventDto } from '../../api';

export type Mood = 'AWAKE' | 'BUSY' | 'SLEEP' | 'WORRIED';

export const C = {
  accent: 'var(--aev-accent)',
  ink: 'var(--aev-ink)',
  muted: 'var(--aev-muted)',
  faint: 'var(--aev-faint)',
  sunken: 'var(--aev-sunken)',
  surface: 'var(--aev-surface)',
  line: 'var(--aev-line)',
  study: 'var(--aev-study)',
  work: 'var(--aev-work)',
  adventure: 'var(--aev-adventure)',
  care: 'var(--aev-care)',
  rest: 'var(--aev-rest)',
  success: 'var(--aev-success)',
  warning: 'var(--aev-warning)',
  danger: 'var(--aev-danger)',
};

const pad = (n: number) => String(n).padStart(2, '0');

export function clock(at: number): string {
  const d = new Date(at);
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function countdown(ms: number): string {
  const total = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  return h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${pad(m)}:${pad(s)}`;
}

export function durationMinutes(min: number): string {
  if (min <= 0) return '0 分';
  if (min < 60) return `${min} 分`;
  return min % 60 === 0 ? `${min / 60} 小时` : `${Math.floor(min / 60)} 小时 ${min % 60} 分`;
}

export function durationSeconds(sec: number): string {
  if (sec <= 0) return '0 分';
  if (sec < 60) return `${sec} 秒`;
  if (sec % 60 !== 0 && sec < 600) return `${Math.floor(sec / 60)} 分 ${sec % 60} 秒`;
  return durationMinutes(Math.round(sec / 60));
}

export function greeting(): string {
  const h = new Date().getHours();
  if (h >= 5 && h <= 10) return '早上好';
  if (h >= 11 && h <= 13) return '中午好';
  if (h >= 14 && h <= 18) return '下午好';
  return '晚上好';
}

export function kindLabel(kind: string): string {
  switch (kind) {
    case 'study':
      return '学习';
    case 'work':
      return '打工';
    case 'adventure':
      return '冒险';
    case 'pk':
      return 'PK';
    case 'care':
      return '照顾';
    default:
      return '出门';
  }
}

export function kindDoing(kind: string): string {
  switch (kind) {
    case 'study':
      return '正在上课';
    case 'work':
      return '正在打工';
    case 'adventure':
      return '正在冒险';
    case 'pk':
      return '正在 PK';
    default:
      return '正在忙';
  }
}

export function kindTint(kind: string): string {
  switch (kind) {
    case 'study':
      return C.study;
    case 'work':
      return C.work;
    case 'adventure':
      return C.adventure;
    case 'care':
      return C.care;
    default:
      return C.accent;
  }
}

export function kindIcon(kind: string) {
  switch (kind) {
    case 'study':
      return BookOpen;
    case 'work':
      return Briefcase;
    case 'adventure':
      return Compass;
    case 'care':
      return Heart;
    default:
      return Sparkles;
  }
}

export function metric(value: number): string {
  return String(Math.round(value));
}

export function friendlyError(error: string): string {
  if (!error) return '';
  if (error.includes('1000100')) return '账号可能还没开通 QQ 宠物（服务器返回 1000100）';
  return error;
}

export const SCHEDULE_TEMPLATES: { name: string; steps: PetScheduleStepDto[]; blurb: string }[] = [
  {
    name: '打工为主',
    blurb: '打工 6 次 → 学习 2 次',
    steps: [
      { id: 't1', kind: 'work', goal: 'count', n: 6, enabled: true, career: 0, attr: '', dur: 0, groupName: '', itemName: '' },
      { id: 't2', kind: 'study', goal: 'count', n: 2, enabled: true, career: 0, attr: '', dur: 0, groupName: '', itemName: '' },
    ],
  },
  {
    name: '冲四维',
    blurb: '学习 6 次 → 冒险 2 次',
    steps: [
      { id: 's1', kind: 'study', goal: 'count', n: 6, enabled: true, career: 0, attr: '', dur: 0, groupName: '', itemName: '' },
      { id: 's2', kind: 'adventure', goal: 'count', n: 2, enabled: true, career: 0, attr: '', dur: 0, groupName: '', itemName: '' },
    ],
  },
  {
    name: '全天冒险',
    blurb: '只做冒险，有体力就跑',
    steps: [
      { id: 'a1', kind: 'adventure', goal: 'forever', n: 0, enabled: true, career: 0, attr: '', dur: 0, groupName: '', itemName: '' },
    ],
  },
];

export function scheduleGoalText(step: PetScheduleStepDto): string {
  if (step.goal === 'forever') return '一直做';
  if (step.goal === 'minutes') return `做 ${durationText(step.n)}`;
  return `做 ${step.n} 次`;
}

export function durationText(minutes: number): string {
  if (minutes < 60) return `${minutes} 分钟`;
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  return m === 0 ? `${h} 小时` : `${h} 小时 ${m} 分`;
}

export function scheduleGroupText(step: PetScheduleStepDto): string {
  if (step.groupName) return step.groupName;
  if (step.kind === 'study') return step.attr ? `${step.attr}属性课` : '自动挑课';
  if (step.kind === 'work') return step.career > 0 ? `职业 #${step.career}` : '自动挑工';
  return '自动挑地图';
}

export function scheduleItemText(step: PetScheduleStepDto): string {
  if (step.itemName) return step.itemName;
  return scheduleGroupText(step);
}

export function ruleThenText(then: string): string {
  return (
    {
      skip_step: '跳过这一步',
      pause: '停下来',
      work: '去打工',
      study: '去学习',
      adventure: '去冒险',
      care: '先照顾',
    } as Record<string, string>
  )[then] ?? then;
}

export function ruleSentenceText(rule: PetScheduleRuleDto): string {
  const whenText =
    rule.cond === 'gold_below'
      ? `金币低于 ${rule.value} 时`
      : rule.cond === 'stamina_below'
        ? `体力低于 ${rule.value} 时`
        : rule.cond === 'clean_below'
          ? `清洁低于 ${rule.value} 时`
          : rule.cond === 'study_fee_unaffordable'
            ? '学费不够时'
            : rule.cond === 'step_unavailable'
              ? '这一步做不了时'
              : '今天学累了时';
  return `${whenText}，${ruleThenText(rule.then)}`;
}

export function parseCsvLine(line: string): string[] {
  const out: string[] = [];
  let cur = '';
  let quoted = false;
  for (let i = 0; i < line.length; i++) {
    const c = line[i];
    if (quoted) {
      if (c === '"' && line[i + 1] === '"') {
        cur += '"';
        i++;
      } else if (c === '"') {
        quoted = false;
      } else {
        cur += c;
      }
    } else if (c === '"') {
      quoted = true;
    } else if (c === ',') {
      out.push(cur);
      cur = '';
    } else {
      cur += c;
    }
  }
  out.push(cur);
  return out.map((x) => x.trim());
}

/** 暂时状态值（心情/体力/清洁不是收益，明细展示时滤掉；对齐 Autoqqpet DailyReport）。 */
export const STATUS_REWARD_NAMES = new Set(['心情值', '体力值', '清洁值', '心情', '体力', '清洁']);

const REWARD_BASES = new Set(['金币', '工分', '力量', '智力', '魅力', '学分', '心情值', '体力值', '清洁值']);
const REWARD_VARIANT_PREFIXES = ['基础', '奖励', '额外'];
const REWARD_TEXT_RE = /^([^\d+-×xX*]{1,8})\s*[+＋]\s*(\d+)/;

export function foldRewardVariant(name: string): string {
  for (const p of REWARD_VARIANT_PREFIXES) {
    if (name.startsWith(p)) {
      const base = name.slice(p.length);
      if (REWARD_BASES.has(base)) return base;
    }
  }
  return name;
}

export function rewardNameOk(name: string): boolean {
  const n = name.trim();
  if (!n || n.length > 8) return false;
  if (/[，、+＋xX×*]/.test(n)) return false;
  if (['收益', '疲惫', '雇佣', '上限'].some((bad) => n.includes(bad))) return false;
  return true;
}

export function cleanRewardName(raw: string): string | null {
  const t = raw.trim();
  if (!t) return null;
  const m = REWARD_TEXT_RE.exec(t);
  const name = (m ? m[1] : t).trim().replace(/[+＋xX×*\s]+$/g, '').trim();
  const folded = foldRewardVariant(name);
  return rewardNameOk(folded) ? folded : null;
}

export function normalizeRewards(rewards: Record<string, number>): [string, number][] {
  const folded = new Map<string, number>();
  for (const [k, v] of Object.entries(rewards)) {
    if (!v) continue;
    const clean = cleanRewardName(k);
    if (!clean) continue;
    folded.set(clean, (folded.get(clean) ?? 0) + v);
  }
  return [...folded.entries()];
}

export function rewardTotal(rewards: [string, number][], name: string): number {
  const target = foldRewardVariant(name);
  return rewards.reduce((sum, [n, v]) => (cleanRewardName(n) === target ? sum + v : sum), 0);
}

export function attrTotal(rewards: [string, number][], targetAttr: string): number {
  if (!targetAttr || targetAttr === '均衡' || targetAttr === '任意') {
    return rewardTotal(rewards, '力量') + rewardTotal(rewards, '智力') + rewardTotal(rewards, '魅力');
  }
  return rewardTotal(rewards, targetAttr);
}

export interface CareerOption {
  value: string;
  label: string;
  detail: string;
}

export function buildCareerOptions(catalog?: PetCatalogSnapshotDto): CareerOption[] {
  const allJobs = catalog?.jobs ?? [];
  const map = new Map<number, string>();
  for (const c of catalog?.careers ?? []) {
    if (c.career > 0 && !map.has(c.career)) {
      map.set(c.career, c.name?.trim() || `职业 ${c.career}`);
    }
  }
  for (const j of allJobs) {
    if (j.career <= 0 || map.has(j.career)) continue;
    const sample = allJobs
      .filter((x) => x.career === j.career)
      .map((x) => x.name)
      .slice(0, 2)
      .join(' / ');
    map.set(
      j.career,
      j.careerName?.trim() || (sample ? `职业 ${j.career}（${sample}）` : `职业 ${j.career}`),
    );
  }
  return [
    { value: '0', label: '自动选最划算', detail: '不固定职业，由调度器在全部已探测职业中择优。' },
    ...Array.from(map.entries()).map(([id, label]) => ({
      value: String(id),
      label,
      detail: `探测职业目录时优先置顶「${label}」。`,
    })),
  ];
}

/** 叙事校验（对齐 Autoqqpet RichText.isNarrative：至少含 2 个汉字才视为有效叙事）。 */
export function isNarrative(text?: string | null): boolean {
  if (!text) return false;
  const matches = text.match(/[\u4e00-\u9fff]/g);
  return (matches?.length ?? 0) >= 2;
}

/** 被好友雇佣时的状态副标题（对齐 Autoqqpet FullSnapshot.employedSubtitle）。 */
export function employedSubtitle(cfg?: PetConfigDto): string {
  if (cfg && !cfg.recallEnabled && cfg.hireAlertOn) {
    return '进度到 71% 会提醒你去召回，之后接着干自己的';
  }
  if (cfg && !cfg.recallEnabled) {
    return '自动召回已关，之后接着干自己的';
  }
  if (cfg?.recallMode === 'immediate') {
    return '会按设置立即召回，之后接着干自己的';
  }
  return '进度到 71% 按设置召回（分成最高），之后接着干自己的';
}

export interface TimelineGroup {
  head: PetTimelineEventDto;
  tail: PetTimelineEventDto;
  count: number;
  totalSeconds: number;
  merged: boolean;
}

/** 折叠相邻同类（且同名）时间线项（对齐 Autoqqpet Snapshot.groupTimeline）。 */
export function groupTimeline(events: PetTimelineEventDto[]): TimelineGroup[] {
  const out: TimelineGroup[] = [];
  for (const e of events) {
    const last = out[out.length - 1];
    if (last && last.head.kind === e.kind && (last.head.name || '') === (e.name || '')) {
      last.tail = e;
      last.count += 1;
      last.totalSeconds += e.seconds;
      last.merged = true;
    } else {
      out.push({
        head: e,
        tail: e,
        count: 1,
        totalSeconds: e.seconds,
        merged: false,
      });
    }
  }
  return out;
}

export type AlertActType = 'recall' | 'settings' | 'spark' | 'diag' | 'claim_mail' | 'dismiss';

export interface AlertActionBtn {
  label: string;
  act: AlertActType;
  group?: string;
}

export interface ResolvedAlertUi {
  title: string;
  primary: AlertActionBtn;
  secondary?: AlertActionBtn;
  showDismissX: boolean;
}

/** 按 alert.id 映射主页提醒条的标题与目标路由（对齐 Autoqqpet AlertActions.forId）。 */
export function resolveAlertActions(alert: PetAlertDto): ResolvedAlertUi {
  switch (alert.id) {
    case 'recall':
      return {
        title: '被好友雇佣提醒',
        primary: { label: '立即召回', act: 'recall' },
        showDismissX: true,
      };
    case 'care_blocked':
      return {
        title: '照顾受阻',
        primary: { label: '去设置 · 照顾与补给', act: 'settings', group: '照顾与补给' },
        showDismissX: true,
      };
    case 'idle':
      return {
        title: '长时间空闲',
        primary: { label: '去设置 · 照顾与补给', act: 'settings', group: '照顾与补给' },
        showDismissX: true,
      };
    case 'fee':
      return {
        title: '学费预算不足',
        primary: { label: '去设置 · 金币与雇佣', act: 'settings', group: '金币与雇佣' },
        showDismissX: true,
      };
    case 'spark':
    case 'spark_tonight':
      return {
        title: alert.id === 'spark_tonight' ? '今晚保火提醒' : '火花提醒',
        primary: { label: '去火花页', act: 'spark' },
        showDismissX: true,
      };
    case 'mail':
      return {
        title: '有未领邮件',
        primary: { label: '一键领邮件', act: 'claim_mail' },
        secondary: { label: '知道了', act: 'dismiss' },
        showDismissX: false,
      };
    case 'pay_tired':
      return {
        title: '学工已疲劳',
        primary: { label: '知道了', act: 'dismiss' },
        showDismissX: false,
      };
    default:
      return {
        title: '宠物提醒',
        primary: { label: '去诊断', act: 'diag' },
        showDismissX: true,
      };
  }
}
