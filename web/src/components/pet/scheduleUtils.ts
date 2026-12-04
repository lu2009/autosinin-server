import type {
  PetCatalogSnapshotDto,
  PetScheduleRuleDto,
  PetScheduleStepDto,
} from '../../api';

export interface ScheduleLiveProgress {
  enabled: boolean;
  cursor: number;
  finished: boolean;
  stepCount: Record<string, number>;
  stepMinutes: Record<string, number>;
}

const VALID_KINDS = ['study', 'work', 'adventure'] as const;
const VALID_GOALS = ['count', 'minutes', 'forever'] as const;
const VALID_ATTRS = ['', '力量', '智力', '魅力', '随机'] as const;
const VALID_CONDS = [
  'gold_below',
  'stamina_below',
  'clean_below',
  'study_fee_unaffordable',
  'step_unavailable',
  'pay_tired',
] as const;
const VALID_THENS = ['pause', 'work', 'study', 'adventure', 'care', 'skip_step'] as const;

export const COUNT_PRESETS = [1, 2, 3, 5, 10] as const;
export const MINUTE_PRESETS = [30, 60, 120, 180] as const;

function clampInt(v: number, min: number, max: number, fallback: number): number {
  const n = Number.isFinite(v) ? Math.round(v) : fallback;
  return Math.max(min, Math.min(max, n));
}

export function normalizeScheduleSteps(
  raw: PetScheduleStepDto[],
  onDowngradeForever?: () => void,
): PetScheduleStepDto[] {
  const seen = new Set<string>();
  let foreverDowngraded = false;
  const out = raw.map((s, i) => {
    let id = (s.id ?? '').trim() || `s${i}`;
    if (seen.has(id)) {
      let k = 2;
      while (seen.has(`${id}-${k}`)) k++;
      id = `${id}-${k}`;
    }
    seen.add(id);
    const kind = (VALID_KINDS as readonly string[]).includes(s.kind) ? s.kind : 'study';
    let goal = (VALID_GOALS as readonly string[]).includes(s.goal) ? s.goal : 'count';
    if (goal === 'forever' && i !== raw.length - 1) {
      goal = 'count';
      foreverDowngraded = true;
    }
    const n =
      goal === 'forever'
        ? 0
        : goal === 'minutes'
          ? clampInt(s.n, 5, 720, 30)
          : clampInt(s.n, 1, 99, 1);
    const attr = (VALID_ATTRS as readonly string[]).includes(s.attr ?? '') ? (s.attr ?? '') : '';
    return {
      ...s,
      id,
      kind,
      sub: Math.max(0, Number(s.sub ?? 0)),
      goal,
      n,
      enabled: s.enabled !== false,
      career: Math.max(0, clampInt(s.career ?? 0, 0, 9999, 0)),
      attr,
      dur: clampInt(s.dur ?? 0, 0, 720, 0),
      groupName: (s.groupName ?? '').slice(0, 40),
      itemName: (s.itemName ?? '').slice(0, 40),
    };
  });
  if (foreverDowngraded && onDowngradeForever) onDowngradeForever();
  return out;
}

export function normalizeScheduleRules(raw: PetScheduleRuleDto[]): PetScheduleRuleDto[] {
  const seen = new Set<string>();
  return raw.slice(0, 20).map((r, i) => {
    let id = (r.id ?? '').trim() || `r${i}`;
    if (seen.has(id)) {
      let k = 2;
      while (seen.has(`${id}-${k}`)) k++;
      id = `${id}-${k}`;
    }
    seen.add(id);
    return {
      ...r,
      id,
      cond: (VALID_CONDS as readonly string[]).includes(r.cond) ? r.cond : 'step_unavailable',
      value: clampInt(r.value ?? 0, 0, 1_000_000, 0),
      then: (VALID_THENS as readonly string[]).includes(r.then) ? r.then : 'skip_step',
    };
  });
}

export interface ScheduleCareerOptions {
  map: Map<number, { id: number; label: string }>;
  list: { id: number; label: string }[];
}

export function buildScheduleCareerOptions(
  catalog?: PetCatalogSnapshotDto,
): ScheduleCareerOptions {
  const allJobs = catalog?.jobs ?? [];
  const careerMap = new Map<number, { id: number; label: string }>();
  for (const c of catalog?.careers ?? []) {
    if (c.career > 0 && !careerMap.has(c.career)) {
      careerMap.set(c.career, { id: c.career, label: c.name?.trim() || `职业 ${c.career}` });
    }
  }
  for (const j of allJobs) {
    if (j.career <= 0 || careerMap.has(j.career)) continue;
    const sampleNames = allJobs
      .filter((x) => x.career === j.career)
      .map((x) => x.name)
      .slice(0, 2)
      .join(' / ');
    const label = j.careerName?.trim()
      ? j.careerName.trim()
      : sampleNames
        ? `职业 ${j.career}（${sampleNames}）`
        : `职业 ${j.career}`;
    careerMap.set(j.career, { id: j.career, label });
  }
  return { map: careerMap, list: Array.from(careerMap.values()) };
}
