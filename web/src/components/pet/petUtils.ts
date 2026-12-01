import { BookOpen, Briefcase, Compass, Heart, Sparkles } from 'lucide-react';
import { PetScheduleRuleDto, PetScheduleStepDto } from '../../api';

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
