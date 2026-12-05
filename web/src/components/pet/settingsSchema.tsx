import { type ReactNode } from 'react';
import { PetConfigDto, PetOverviewDto } from '../../api';
import { type FriendListKind } from './FriendListSheet';
import {
  SettingChoiceRow,
  SettingNavRow,
  SettingNumberRow,
  SettingSwitchRow,
  SettingTextRow,
  SettingTimeRow,
} from './SettingsControls';

export interface SettingItemDef {
  id: string;
  group: string;
  searchText: string;
  visible?: (d: PetConfigDto) => boolean;
  render: (d: PetConfigDto) => ReactNode;
}

export interface RiskConfirmState {
  title: string;
  description: string;
  onConfirm: () => void;
}

export interface SettingsSchemaContext {
  pet: PetOverviewDto;
  careerOptions: Array<{ value: string; label: string; detail?: string }>;
  commit: (updater: (prev: PetConfigDto) => PetConfigDto) => void;
  set: <K extends keyof PetConfigDto>(key: K, value: PetConfigDto[K]) => void;
  onPause: (minutes: number) => void;
  setRiskConfirm: (next: RiskConfirmState | null) => void;
  setFriendListModal: (which: FriendListKind | null) => void;
  onOpenSpark?: () => void;
  onOpenPk?: () => void;
}

export const GROUPS = [
  '后台运行',
  '干活',
  '金币与雇佣',
  '被好友雇走',
  '照顾与补给',
  '每日白捡',
  '火花',
  'PK',
  '帮好友照顾',
  '好友名单',
  '数据与报告',
] as const;

type GroupName = (typeof GROUPS)[number];
type BoolKey = Exclude<{ [K in keyof PetConfigDto]: PetConfigDto[K] extends boolean | undefined ? K : never }[keyof PetConfigDto], undefined>;
type NumKey = Exclude<{ [K in keyof PetConfigDto]: PetConfigDto[K] extends number | undefined ? K : never }[keyof PetConfigDto], undefined>;
type StrKey = Exclude<{ [K in keyof PetConfigDto]: PetConfigDto[K] extends string | undefined ? K : never }[keyof PetConfigDto], undefined>;
type ChoiceOpt = { value: string; label: string; detail?: string };

export function buildSettingsItems({
  pet,
  careerOptions,
  commit,
  set,
  onPause,
  setRiskConfirm,
  setFriendListModal,
  onOpenSpark,
  onOpenPk,
}: SettingsSchemaContext): SettingItemDef[] {
  const sw = (
    id: BoolKey,
    group: GroupName,
    searchText: string,
    label: string,
    onHint: string | ((d: PetConfigDto) => string),
    offHint: string,
    opts?: {
      visible?: (d: PetConfigDto) => boolean;
      checked?: (d: PetConfigDto) => boolean;
      onChange?: (v: boolean) => void;
    },
  ): SettingItemDef => ({
    id,
    group,
    searchText,
    visible: opts?.visible,
    render: (d) => (
      <SettingSwitchRow
        label={label}
        onHint={typeof onHint === 'function' ? onHint(d) : onHint}
        offHint={offHint}
        checked={opts?.checked ? opts.checked(d) : Boolean(d[id])}
        onChange={opts?.onChange ?? ((v) => set(id, v as PetConfigDto[typeof id]))}
      />
    ),
  });

  const num = (
    id: string,
    group: GroupName,
    searchText: string,
    label: string,
    opts: {
      key?: NumKey;
      hint?: string | ((d: PetConfigDto) => string);
      min: number;
      max: number;
      step?: number;
      unit?: string;
      presets?: number[];
      unlimitedValue?: number;
      defaultValue?: number;
      visible?: (d: PetConfigDto) => boolean;
      value?: (d: PetConfigDto) => number;
      onChange?: (v: number) => void;
    },
  ): SettingItemDef => {
    const fieldKey = (opts.key ?? id) as NumKey;
    return {
      id,
      group,
      searchText,
      visible: opts.visible,
      render: (d) => (
        <SettingNumberRow
          label={label}
          hint={typeof opts.hint === 'function' ? opts.hint(d) : opts.hint}
          value={opts.value ? opts.value(d) : Number(d[fieldKey] ?? opts.defaultValue ?? 0)}
          min={opts.min}
          max={opts.max}
          step={opts.step}
          unit={opts.unit}
          presets={opts.presets}
          unlimitedValue={opts.unlimitedValue}
          onChange={opts.onChange ?? ((v) => set(fieldKey, v as PetConfigDto[typeof fieldKey]))}
        />
      ),
    };
  };

  const choice = (
    id: keyof PetConfigDto,
    group: GroupName,
    searchText: string,
    label: string,
    options: ChoiceOpt[],
    opts?: {
      visible?: (d: PetConfigDto) => boolean;
      value?: (d: PetConfigDto) => string;
      onChange?: (v: string) => void;
    },
  ): SettingItemDef => ({
    id,
    group,
    searchText,
    visible: opts?.visible,
    render: (d) => (
      <SettingChoiceRow
        label={label}
        value={opts?.value ? opts.value(d) : String(d[id] ?? '')}
        options={options}
        onChange={opts?.onChange ?? ((v) => set(id, v as PetConfigDto[typeof id]))}
      />
    ),
  });

  const text = (
    id: StrKey,
    group: GroupName,
    searchText: string,
    label: string,
    opts: { hint?: string; placeholder?: string; visible?: (d: PetConfigDto) => boolean },
  ): SettingItemDef => ({
    id,
    group,
    searchText,
    visible: opts.visible,
    render: (d) => (
      <SettingTextRow
        label={label}
        hint={opts.hint}
        value={String(d[id] ?? '')}
        placeholder={opts.placeholder}
        onChange={(v) => set(id, v as PetConfigDto[typeof id])}
      />
    ),
  });

  const time = (
    id: NumKey,
    group: GroupName,
    searchText: string,
    label: string,
    defaultMin: number,
    opts?: { hint?: string; visible?: (d: PetConfigDto) => boolean },
  ): SettingItemDef => ({
    id,
    group,
    searchText,
    visible: opts?.visible,
    render: (d) => (
      <SettingTimeRow
        label={label}
        hint={opts?.hint}
        minutes={Number(d[id] ?? defaultMin)}
        onChange={(v) => set(id, v as PetConfigDto[typeof id])}
      />
    ),
  });

  const renderFriendListRow = (which: Exclude<FriendListKind, 'spark'>, d: PetConfigDto) => {
    const isHire = which === 'hire';
    const list = (isHire ? d.hireList : d.friendList) ?? [];
    const mode: 'wl' | 'bl' = isHire
      ? d.hireListMode === 'bl' ? 'bl' : 'wl'
      : d.friendListMode === 'wl' ? 'wl' : 'bl';
    const summary =
      list.length === 0
        ? isHire ? '不限 · 开工时自动挑最合适的' : '不限 · 正常与所有好友互动'
        : mode === 'wl'
          ? `白名单 · 只${isHire ? '雇' : '和'}勾选的 ${list.length} 位好友`
          : `黑名单 · 排除勾选的 ${list.length} 位好友`;
    return (
      <SettingNavRow
        label={isHire ? '雇佣名单' : '互动名单'}
        summary={summary}
        onClick={() => setFriendListModal(which)}
      />
    );
  };

  return [
    // 1. 后台运行
    sw('enabled', '后台运行', '宠物托管 总开关 tg kg', '宠物托管',
      '服务端按当前策略自动巡检并安排任务。', '已暂停，调度器不会发送任何宠物协议包。'),
    {
      id: 'quickPause',
      group: '后台运行',
      searchText: '临时暂停 远程暂停 恢复 zt hf',
      render: () => {
        const paused = pet.pausedUntilMs > Date.now();
        return (
          <div className="space-y-2 px-4 py-3">
            <div>
              <div className="text-[14px] font-medium text-[var(--label-primary)]">临时暂停</div>
              <div className="mt-0.5 text-[12px] text-[var(--label-secondary)]">
                {paused ? '当前处于手动暂停中，到期后自动恢复。' : '需要手动操作 QQ 宠物时，可先暂停一段时间。'}
              </div>
            </div>
            <div className="flex flex-wrap gap-1.5">
              {[
                { min: 30, label: '30 分钟' },
                { min: 60, label: '1 小时' },
                { min: 120, label: '2 小时' },
                { min: 480, label: '8 小时' },
              ].map((opt) => (
                <button
                  key={opt.min}
                  type="button"
                  onClick={() => onPause(opt.min)}
                  className="rounded-full bg-[var(--bg-sunken)] px-3 py-1 text-[12px] font-medium text-[var(--label-primary)] transition-colors hover:bg-[var(--tint-blue-soft)] hover:text-[var(--tint-blue)]"
                >
                  暂停 {opt.label}
                </button>
              ))}
              {paused && (
                <button
                  type="button"
                  onClick={() => onPause(0)}
                  className="rounded-full bg-[var(--tint-blue)] px-3 py-1 text-[12px] font-medium text-white"
                >
                  立即恢复
                </button>
              )}
            </div>
          </div>
        );
      },
    },
    sw('nightPauseEnabled', '后台运行', '夜间暂停 休眠 yj zt', '夜间暂停',
      '在设定的夜间时段（默认 1:30–6:30）不发任何请求：不派新活、不照顾、不轮询，到期的任务也先不结算。', '夜间也照常跑。'),
    time('nightStartMin', '后台运行', '夜间暂停开始 时间 yj ks', '夜间暂停开始', 90,
      { hint: '开始晚于结束就是跨过零点，比如 23:00 到 02:00。', visible: (d) => d.nightPauseEnabled }),
    time('nightEndMin', '后台运行', '夜间暂停结束 时间 yj js', '夜间暂停结束', 390,
      { visible: (d) => d.nightPauseEnabled }),
    num('idleRecheckSeconds', '后台运行', '巡检周期 空闲间隔 xj zq', '空闲巡检周期',
      { hint: '无进行中任务时，每隔多久重新检查一次', min: 60, max: 86400, unit: '秒', presets: [180, 300, 600, 1200] }),
    num('actionDelay', '后台运行', '动作间隔 延迟 毫秒 dz jg yc', '单步动作最大延迟',
      { key: 'maxActionDelayMs', hint: (d) => `最小 ${d.minActionDelayMs}ms · 随机抖动防风控`, min: 0, max: 60000, unit: 'ms', presets: [800, 1500, 3000] }),
    num('windowWrapUpMinutes', '后台运行', '出窗收尾 提前分钟 sw ck', '出窗前收尾提前量',
      { hint: '临近在线窗口结束前仅处理照顾与被雇打工收尾（不打断自家任务）', min: 0, max: 60, unit: '分', presets: [0, 5, 10, 15] }),

    // 2. 干活策略
    choice('rankMode', '干活', '冲榜模式 工分榜 学分榜 疲劳 cb gf xf pl', '冲榜模式', [
      { value: 'OFF', label: '关闭', detail: '按下方常规干活方式、最优目标与疲劳规则调度。' },
      { value: 'WORK_POINTS', label: '冲工分榜', detail: '无视疲劳刹车与净亏限制，全天按工分/小时最大化持续打工；仅守预留金币底线。' },
      { value: 'STUDY_CREDITS', label: '冲学分榜', detail: '无视疲劳停课线，全属性按学分/小时最大化持续上课；学费不足时临时回血。' },
    ], {
      value: (d) => d.rankMode ?? 'OFF',
      onChange: (v) => set('rankMode', v as PetConfigDto['rankMode']),
    }),
    choice('advMode', '干活', '运行模式 最优调度 只冒险 学习优先 打工优先 ms zy mx', '干活方式', [
      { value: 'auto', label: '最优调度', detail: '按自动目标算今天的最优安排，每做完一趟重新算。' },
      { value: 'only', label: '只冒险', detail: '不学习、不打工，只刷冒险；到顶后自动回退学工。' },
      { value: 'mix', label: '学习优先', detail: '旧逻辑，疲惫后转冒险。' },
      { value: 'work', label: '打工优先', detail: '旧逻辑，疲惫后转冒险。' },
    ], {
      onChange: (v) =>
        commit((prev) => ({
          ...prev,
          advMode: v,
          usePlanner: v === 'auto',
          workEnabled: v !== 'only',
          studyEnabled: v !== 'only',
          adventureEnabled: true,
        })),
      visible: (d) => !d.rankMode || d.rankMode === 'OFF',
    }),
    choice('goal', '干活', '优先目标 金币 工分 属性 mb jb gf sx', '最优目标', [
      { value: 'GOLD', label: '金币优先', detail: '今天以攒金币为主，冒险金币也算在内。' },
      { value: 'POINTS', label: '工分优先', detail: '今天以攒工分为主，但最终金币不能比早上少；按当时折扣算净亏钱的工不排。' },
      { value: 'ATTR', label: '属性优先', detail: '今天以练属性为主，但最终金币不能比早上少。' },
    ], { visible: (d) => (!d.rankMode || d.rankMode === 'OFF') && d.advMode === 'auto', onChange: (v) => set('goal', v as PetConfigDto['goal']) }),
    sw('balancedStudy', '干活', '均衡学习 轮转 力量 智力 魅力 jh xx lz', '均衡学习轮转',
      '按 力量 → 智力 → 魅力 轮流排课，指针跨天保留。', '按下方「主修属性」固定选课。',
      { visible: (d) => d.rankMode === 'STUDY_CREDITS' || ((!d.rankMode || d.rankMode === 'OFF') && (d.advMode === 'auto' || d.advMode === 'mix')) }),
    choice('studyAttr', '干活', '主修属性 力量 智力 魅力 sx ll zl ml', '主修属性', [
      { value: '', label: '任意', detail: '不限属性，按单课收益最高选择。' },
      { value: '力量', label: '力量', detail: '优先选择加力量的课程。' },
      { value: '智力', label: '智力', detail: '优先选择加智力的课程。' },
      { value: '魅力', label: '魅力', detail: '优先选择加魅力的课程。' },
    ], { visible: (d) => !d.balancedStudy && (d.rankMode === 'STUDY_CREDITS' || ((!d.rankMode || d.rankMode === 'OFF') && (d.advMode === 'auto' || d.advMode === 'mix'))) }),
    choice('studyBrake', '干活', '疲劳刹车 8小时 12小时 pl sc', '学习停课线', [
      { value: 'none', label: '不设线', detail: '属性优先时打折也照上，属性总量最大。' },
      { value: 'no10', label: '一折时段停课', detail: '学工累计过 12 小时就停课，默认这挡。' },
      { value: 'full', label: '只在全额时段上课', detail: '学工累计过 8 小时就停课。' },
    ], { visible: (d) => (!d.rankMode || d.rankMode === 'OFF') && d.advMode === 'auto' && d.goal === 'ATTR' }),
    sw('weatherGuard', '干活', '天气守卫 零金币 提前召回 tq sw', '天色不对自动召回',
      '自动或排班派出的冒险刚出发就发现天色不对时，立刻召回重新出发。手动开的冒险不查。', '天色不对的冒险也照常跑完。'),
    text('preferAdventureName', '干活', '指定冒险 名称 mx', '指定冒险名称', {
      hint: '留空由调度器自动选择；填名字后只刷匹配冒险',
      placeholder: '留空自动选择',
      visible: (d) => d.advMode === 'only' || (!d.workEnabled && !d.studyEnabled && d.adventureEnabled),
    }),
    num('taskGapSeconds', '干活', '全局任务间隔 结算间隔 短冒险间隔 节奏 rw dmx jg', '任务间隔', {
      hint: '一件任务做完后隔几秒再开下一件（0 = 一件接一件不停；同步作为短冒险冷却）',
      min: 0, max: 600, unit: '秒', presets: [5, 10, 20, 30],
      onChange: (v) => commit((prev) => ({ ...prev, taskGapSeconds: v, shortAdvGapSeconds: v })),
    }),
    num('settleGraceSeconds', '干活', '结算宽限 缓冲 js kx', '结算等待',
      { hint: '任务时间到了之后，等几秒再去结算（0 = 到点马上结算）', min: 0, max: 120, unit: '秒', presets: [5, 10, 15] }),
    num('payTiredMinutes', '干活', '学工疲劳线 480 分钟 pl', '学工疲劳阈值',
      { hint: '累计学习+打工达到该时长后触发疲劳提醒', min: 60, max: 1440, unit: '分', presets: [480, 720] }),
    num('encourageTimes', '干活', '鼓励次数 开启鼓励 任务鼓励 gl cs', '学习/打工鼓励次数', {
      hint: '0 = 不自动鼓励；第 1 次在开工后立刻发，其余在进行中按间隔陆续补上（最多 10 次）',
      min: 0, max: 10, unit: '次', presets: [0, 1, 3],
      value: (d) => (d.encourageEnabled ? d.encourageTimes : 0),
      onChange: (v) => commit((prev) => ({ ...prev, encourageTimes: v, encourageEnabled: v > 0 })),
    }),
    num('dailyCaps', '干活', '每日上限 打工 学习 冒险 sx dg xx mx', '每日打工次数上限', {
      key: 'maxWorkPerDay',
      hint: (d) => `学习上限 ${d.maxStudyPerDay || '不限'} · 冒险上限 ${d.maxAdventurePerDay || '不限'}`,
      min: 0, max: 500, unit: '次', unlimitedValue: 0, presets: [10, 20, 40],
    }),
    sw('pageRulesGate', '干活', '页面规则门禁 道具 mj dj', '开工前走页面门禁',
      '派活前先走与官方页面一致的校验流程，更稳妥。', '直接发开工协议，减少额外读包。'),
    choice('preferCareerType', '干活', '优先职业 打工职业 zy dg', '优先打工职业', careerOptions, {
      visible: (d) => d.rankMode === 'WORK_POINTS' || ((!d.rankMode || d.rankMode === 'OFF') && d.advMode !== 'only'),
      value: (d) => String(d.preferCareerType || 0),
      onChange: (v) => set('preferCareerType', Number(v)),
    }),
    num('careerProbeLimit', '干活', '职业探测数量 扫描 zy tc', '职业目录探测数',
      { hint: '每轮最多扫描几个已解锁职业的岗位（越大越全但读包越多）', min: 1, max: 20, unit: '个', presets: [3, 5, 8, 12], visible: (d) => d.advMode !== 'only' }),
    num('adventureEvGoldHint', '干活', '冒险单趟金币参考值 mx jb', '冒险期望金币提示',
      { hint: '目录未标明冒险金币且尚无学习样本时的默认单趟估值', min: 0, max: 5000, unit: '币', presets: [0, 15, 30, 50] }),
    sw('workItemEnabled', '干活', '打工使用道具 自动使用任务道具 dg dj', '打工自动用加成道具',
      '每趟打工开始后自动用一瓶打工加成道具（元气美式/波波奶茶等，每杯 +500 金币）；背包里没有就跳过。', '不自动喝。', {
        checked: (d) => d.workItemEnabled || d.useTaskItems,
        onChange: (v) => commit((prev) => ({ ...prev, workItemEnabled: v, studyItemEnabled: prev.studyItemEnabled || prev.useTaskItems, useTaskItems: false })),
      }),
    sw('studyItemEnabled', '干活', '学习使用道具 自动使用任务道具 xx dj', '学习自动用加成道具',
      '每趟学习开始后自动用一瓶学习加成道具（高钙奶/咕噜酸奶等，每杯 +1 属性）；每趟限 1 杯，背包里没有就跳过。', '不自动喝。', {
        checked: (d) => d.studyItemEnabled || d.useTaskItems,
        onChange: (v) => commit((prev) => ({ ...prev, studyItemEnabled: v, workItemEnabled: prev.workItemEnabled || prev.useTaskItems, useTaskItems: false })),
      }),

    // 3. 金币与雇佣
    num('reserveGold', '金币与雇佣', '预留金币 底线 yl jb', '金币底线',
      { hint: '交学费后至少还剩这么多金币（0 = 不留底，能花就花）', min: 0, max: 999999, unit: '币', presets: [0, 500, 2000, 5000] }),
    num('dailySpendCapGold', '金币与雇佣', '每日支出上限 预算 zc ys', '每日模块支出上限',
      { hint: '今日补给与学费累计支出达到上限后停止花费金币', min: 0, max: 999999, unit: '币', presets: [500, 1500, 3000, 5000] }),
    num('attrLossBudget', '金币与雇佣', '属性模式允许亏损预算 sx ks ys', '今日可亏金币',
      { hint: '属性优先时，今天最多净花这么多金币上课，不为了保住金币先去赚钱（0 = 一分不亏）', min: 0, max: 999999, unit: '币', presets: [0, 500, 1500], visible: (d) => (!d.rankMode || d.rankMode === 'OFF') && d.advMode === 'auto' && d.goal === 'ATTR' }),
    sw('autoHireFriend', '金币与雇佣', '自动雇佣好友打工 gy hy', '开工雇佣好友',
      '开工时雇佣一个好友，优先挑加成最高的，不能雇就换下一个。', '只干自己的。'),
    num('hireMaxPerDay', '金币与雇佣', '每日雇佣上限 gy sx', '每天最多雇几次',
      { min: 0, max: 100, unit: '次', unlimitedValue: 0, presets: [3, 5, 10], visible: (d) => d.autoHireFriend }),
    num('hireProbeLimit', '金币与雇佣', '雇佣探测人数 gy tc', '单轮雇佣探测人数',
      { hint: '每次打工前最多探测几位好友的可雇状态', min: 1, max: 20, unit: '人', presets: [3, 5, 8], visible: (d) => d.autoHireFriend }),
    {
      id: 'hireList',
      group: '金币与雇佣',
      searchText: '雇佣名单 雇佣黑名单 雇佣白名单 模式 白名单 黑名单 QQ号 gy md hmd',
      visible: (d) => d.autoHireFriend,
      render: (d) => renderFriendListRow('hire', d),
    },

    // 4. 被好友雇走
    sw('recallEnabled', '被好友雇走', '被雇自动召回 zh gz', '被雇走时自动召回',
      '确认被好友雇走后，进度到 71% 自动叫回来：拿满基础工资和 75% 分成，干完不召回只拿 10% 分成。', '不召回，让它干完。'),
    choice('recallMode', '被好友雇走', '召回时机 立刻召回 高分成 zh sj', '什么时候召回', [
      { value: 'best_split', label: '拿到大头再召回', detail: '进度过 71% 时召回，分成最多。' },
      { value: 'immediate', label: '立刻召回', detail: '一发现就叫回来。' },
    ], { visible: (d) => d.recallEnabled }),
    num('recallAtProgress', '被好友雇走', '召回进度 比例 zh jd bl', '召回进度阈值',
      { hint: '进度达到该比例时触发召回（如 0.71 = 71%）', min: 0.1, max: 0.99, step: 0.01, presets: [0.5, 0.71, 0.85], visible: (d) => d.recallEnabled && d.recallMode !== 'immediate' }),
    sw('recallExternalOn', '被好友雇走', '外部打工直接召回 wb dg zh', '增强识别',
      '认不出是不是被雇走时也直接按上面的时机召回，不再核对通知。包括你在 QQ 里亲手开的工，它会被中途叫回、按当时进度结算。',
      '只处理确认被好友雇走的打工，亲手开的不动。', {
        visible: (d) => d.recallEnabled,
        onChange: (v) => {
          if (v) {
            setRiskConfirm({
              title: '确认开启外部打工召回？',
              description: '开启后，任何不是本模块发起的打工（包括你在手机 QQ 上手动开的打工）达到进度后都可能被召回。',
              onConfirm: () => {
                setRiskConfirm(null);
                set('recallExternalOn', true);
              },
            });
          } else {
            set('recallExternalOn', false);
          }
        },
      }),
    sw('hiredPollEnabled', '被好友雇走', '被雇通知轮询 提醒 gz tz', '检查是否被雇佣',
      '每 10 分钟看一眼 QQ 宠物的消息，找“雇佣了你”的通知。', '不看。认不出被雇佣，自动召回和提醒都不会生效。'),
    sw('hireAlertOn', '被好友雇走', '被雇站内提醒 gz tx', '被雇佣时提醒',
      '确认被好友雇走、进度到 71% 时发通知提醒你去召回，自动召回开着时不提醒。', '不提醒。'),

    // 5. 照顾与补给
    sw('careEnabled', '照顾与补给', '自动照顾 喂食 洗澡 zg ws xz', '自动照顾宠物',
      '体力或清洁低于阈值时自动喂食/洗澡并在需要时补货。', '不自动喂食或洗澡。'),
    num('feedThreshold', '照顾与补给', '体力阈值 喂食 tl yz', '体力低于多少就喂',
      { min: 1, max: 99, presets: [40, 60, 75], visible: (d) => d.careEnabled }),
    num('cleanThreshold', '照顾与补给', '清洁阈值 洗澡 qj yz', '清洁低于多少就洗',
      { min: 1, max: 99, presets: [40, 60, 75], visible: (d) => d.careEnabled }),
    sw('autoBuyFood', '照顾与补给', '自动买饼干 补货 bg bh', '缺粮自动买饼干',
      (d) => `库存不足时按 ${d.foodRestock} 个补货（受当日支出上限保护，不被预留金币锁死）。`,
      '仅消耗背包已有食物，不花金币购买。', { visible: (d) => d.careEnabled }),
    sw('autoBuyBath', '照顾与补给', '自动买香皂 补货 xz bh', '缺浴品自动买香皂',
      (d) => `库存不足时按 ${d.bathRestock} 个补货（受当日支出上限保护，不被预留金币锁死）。`,
      '仅消耗背包已有洗浴用品，不花金币购买。', { visible: (d) => d.careEnabled }),
    sw('feedFull', '照顾与补给', '喂到满 体力满 ws m', '饱食不足马上喂',
      '照顾检查时只要饱食没满就喂到满，不等低于体力地板。', '体力低于地板了才喂（默认）。',
      { visible: (d) => d.careEnabled }),
    num('maxCareActionsPerCycle', '照顾与补给', '单轮最多照顾次数 zg cs', '单轮最多照顾次数',
      { min: 1, max: 30, unit: '次', presets: [10, 20, 30], visible: (d) => d.careEnabled }),
    num('biscuitPrice', '照顾与补给', '饼干单价 成本 bg jg', '饼干单价',
      { hint: '最优调度按此单价核算每块饼干的补给账', min: 0, max: 500, unit: '币', presets: [5, 10, 20], visible: (d) => d.careEnabled }),
    num('soapPrice', '照顾与补给', '香皂单价 成本 xz jg', '香皂片单价',
      { hint: '最优调度按此单价核算每片香皂的补给账', min: 0, max: 500, unit: '币', presets: [2, 5, 10], visible: (d) => d.careEnabled }),

    // 6. 每日白捡
    sw('checkinEnabled', '每日白捡', '每日签到 领食物 qd', '每日签到领食物',
      '每天领一次签到送的饼干。', '不自动领。'),
    sw('mailEnabled', '每日白捡', '一键领信箱 邮件 xx yj', '信箱一键领取',
      '每 6 小时一键领一次信箱奖励；没有可领的就跳过。', '不自动领。'),
    sw('dailyItemEnabled', '每日白捡', '每日免费道具 mf dj', '每日领学习道具',
      '每天领一次免费学习道具（高钙奶 ×1，出门学习可用）；已经领过会跳过。', '不自动领。'),
    sw('coinBagEnabled', '每日白捡', '自动领金币袋 jbd', '自动领福袋',
      (d) => `每 ${d.coinBagEveryMin} 分钟检查一次，${d.coinBagMaxPerDay < 0 ? '每日不限次数' : `每日上限 ${d.coinBagMaxPerDay} 次`}。`,
      '不领福袋。'),
    num('coinBagEveryMin', '每日白捡', '金币袋探测间隔 扫描间隔 jbd jg', '福袋扫描间隔',
      { hint: '每隔多少分钟扫描一次自己名下与好友头像上的福袋（默认 5 分钟）', min: 1, max: 60, unit: '分钟', presets: [1, 3, 5, 10], visible: (d) => d.coinBagEnabled }),
    num('coinBagMaxPerDay', '每日白捡', '金币袋每日上限 jbd sx', '每天最多领福袋',
      { hint: '-1 表示不限次数（默认）；正数限制每天最多领几个', min: -1, max: 50, unit: '次', presets: [-1, 3, 5, 10], visible: (d) => d.coinBagEnabled }),
    sw('vipGiftEnabled', '每日白捡', 'VIP 礼包 svip', '每日领 SVIP 礼包',
      '每天自动领取 SVIP 每日礼包（点券、饼干等）；不是 SVIP 或今天已领过会跳过。', '不自动领取。'),
    sw('diaryLikeEnabled', '每日白捡', '日记点赞 rj dz', '日记点赞',
      (d) => `每天自动给最近 ${d.diaryLikeTailDays} 天的日记点赞。`, '不自动点赞日记。'),
    num('diaryLikeTailDays', '每日白捡', '日记点赞天数 rj ts', '点赞最近天数',
      { min: 1, max: 30, unit: '天', presets: [3, 7, 14], visible: (d) => d.diaryLikeEnabled }),
    sw('adGiftOn', '每日白捡', '每日广告福利 广告 gg fl', '每日广告福利',
      '每天自动通过协议领取一次每日广告免费福利（rewardType 61）。', '不自动领取每日广告免费福利。'),
    sw('adCoinOn', '每日白捡', '结算广告金币 广告 gg jb', '结算广告金币',
      '打工结算后自动领取结算页的广告金币（rewardType 60）。', '打工结算后不自动领取结算广告金币。'),
    num('adSweepMax', '每日白捡', '历史广告补领 每次扫描条数 广告 gg bl', '历史广告补领每次扫描条数',
      { hint: '每次在「诊断」启动历史广告补领时最多扫描多少条《出门记录》，0 = 不限（一直扫到最早一条），默认 500。', min: 0, max: 2000, unit: '条', presets: [0, 200, 500, 1000], defaultValue: 500 }),

    // 7. 火花与摸好友
    {
      id: 'spark',
      group: '火花',
      searchText: '火花 自动互踩 回踩访客 每天最多踩 每轮最多 断火提醒 今晚熄灭提醒 晚间提醒时间 火花名单 hh hc',
      render: (d) => {
        const tags = [
          d.sparkEnabled ? '每天自动踩' : null,
          d.sparkEnabled && d.sparkReturnEnabled ? '回踩' : null,
          d.sparkEnabled && d.sparkTonightOn ? '熄灭提醒' : null,
          d.sparkEnabled && d.sparkRemindOn ? '快清零提醒' : null,
        ].filter(Boolean);
        return (
          <SettingNavRow
            label="火花"
            summary={tags.length > 0 ? `${tags.join(' · ')}（点此去火花页设置与管理名单）` : '未开启 · 点此去火花页设置与管理名单'}
            onClick={() => onOpenSpark?.()}
          />
        );
      },
    },
    sw('friendPat', '火花', '好友摸摸 独立摸好友 hy mm', '自动摸好友',
      '每天把好友的宠物各摸一次，好友心情 +2；火花名单排除的人不摸（不依赖上方「自动好友互动」开关）。', '不自动摸。'),
    sw('patSparkOnly', '火花', '只摸有火花好友 mm hh', '只摸有火花的好友',
      '只摸火花列表里的好友，普通好友不摸。', '所有好友都摸。', { visible: (d) => d.friendPat }),

    // 8. PK
    {
      id: 'pk',
      group: 'PK',
      searchText: '自动 PK 对战 输了拉黑 每日上限 触发概率 战力比例 门槛 pk dz lh sx gl zl',
      render: (d) => (
        <SettingNavRow
          label="PK"
          summary={
            d.pkEnabled
              ? `已开启 · 每天 ${d.pkMaxPerDay} 场 · 挑 ≤${d.pkMarginPct}%（点此去 PK 页管理）`
              : '未开启 · 点此去 PK 页配置与查看战绩'
          }
          onClick={() => onOpenPk?.()}
        />
      ),
    },

    // 9. 帮好友照顾
    sw('friendCareEnabled', '帮好友照顾', '帮好友照顾 代喂 代洗 hy zg dw dx', '替好友喂食洗澡',
      '好友饿了脏了，用你自己的饼干和香皂帮一把。', '只照顾自己的宠物。'),
    num('friendCareFloor', '帮好友照顾', '代照顾触发线 hy zg', '好友低于多少才帮',
      { min: 1, max: 99, presets: [40, 60, 80], visible: (d) => d.friendCareEnabled }),
    num('friendCareMaxPerDay', '帮好友照顾', '代照顾每日上限 hy zg sx', '每天最多帮几次',
      { min: 1, max: 100, unit: '次', presets: [5, 10, 20], visible: (d) => d.friendCareEnabled }),
    sw('friendOneClickEnabled', '帮好友照顾', '好友一键照顾 yj zg', '好友一键照顾',
      (d) => `优先使用一键照顾（每日上限 ${d.friendOneClickMaxPerDay} 次）。`, '不用一键照顾。',
      { visible: (d) => d.friendCareEnabled }),
    sw('feedPushEnabled', '帮好友照顾', '代照顾发送推送 ts', '喂完告诉对方',
      '替好友喂完，给对方发一条“我喂了你的宠物”，和在 QQ 里亲手喂一样。', '悄悄喂，对方收不到通知。',
      { visible: (d) => d.friendCareEnabled }),

    // 10. 好友名单
    sw('friendEnabled', '好友名单', '好友互动 串门 踩踩 摸摸 hy hd cm', '自动好友互动',
      '按设定间隔自动访问好友、踩踩、摸摸并领福袋。', '关闭自动好友写包互动（默认安全姿态）。'),
    num('friendIntervalMinutes', '好友名单', '好友互动间隔 hy jg', '互动间隔',
      { min: 5, max: 1440, unit: '分', presets: [30, 60, 120], visible: (d) => d.friendEnabled }),
    {
      id: 'friendList',
      group: '好友名单',
      searchText: '互动名单 互动黑名单 互动白名单 模式 白名单 黑名单 QQ号 hy md',
      visible: (d) => d.friendEnabled,
      render: (d) => renderFriendListRow('friend', d),
    },
    num('friendMaxPerCycle', '好友名单', '单轮最多互动人数 hy sx', '单轮最多互动好友',
      { min: 1, max: 50, unit: '人', presets: [3, 5, 10], visible: (d) => d.friendEnabled }),
    sw('friendVisit', '好友名单', '好友串门 访问 hy cm', '好友串门访问',
      '互动时访问好友空间并顺手领福袋。', '跳过串门访问。', { visible: (d) => d.friendEnabled }),
    sw('friendPoke', '好友名单', '好友踩踩 hy cc', '给好友踩一踩',
      '互动时执行踩踩动作。', '跳过踩踩。', { visible: (d) => d.friendEnabled }),
    sw('likeBackEnabled', '好友名单', '自动回踩 访客 hc fk', '自动回踩来访好友',
      '对今天来踩过你的好友自动回踩。', '不自动回踩来访记录。', { visible: (d) => d.friendEnabled }),
    num('friendRosterRefreshMinutes', '好友名单', '好友池缓存 刷新间隔 hy hc sx', '好友池缓存刷新间隔',
      { hint: '设为 0 表示仅手动刷新，不自动拉取好友池', min: 0, max: 10080, unit: '分', presets: [0, 180, 360, 720] }),

    // 11. 数据与报告
    sw('settleClaimOn', '数据与报告', '到期主动结算 action 1000 js', '到期发领奖',
      '到点像在 QQ 页面里一样点一下领奖。', '不点，等服务器到点自己结算。'),
    sw('learnRewardsOn', '数据与报告', '收益学习 自动补价 sy xx', '用实收校准收益',
      '目录不报金币的岗位，用它过去真实拿到的金币参与比价。', '只按目录上的数字比价。'),
    sw('progressOn', '数据与报告', '读取任务进度叙事 jd xs', '实时任务叙事',
      '主页显示宠物此刻在做什么，比如“正在为客人占卜…”。', '只显示任务名与倒计时。'),
    sw('settleViewOn', '数据与报告', '读取结算奖励详情 js xq', '读结算明细',
      '每次结算读服务器的奖励明细：算进今日收益，也用来判断哪一档干累了。', '不读明细，疲劳只按目录读数判断。'),
    sw('attrReadOn', '数据与报告', '读取力量智力魅力属性 sx', '读属性与战力',
      '每小时读一次力量、智力、魅力，主页显示，PK 也按真实战力挑对手。', '不读，主页不显示属性，PK 只按名单挑。'),
    sw('expReadOn', '数据与报告', '读取今日经验进度 jy', '读每日经验',
      '每小时读一次今日经验和各项任务进度，主页显示。', '不读。'),
    sw('dailyReportOn', '数据与报告', '生成每日日报 rb', '每日报告',
      '每天零点把昨天做了什么、赚了多少归档，主页能看到（保留最近 30 天）。', '不生成报告。'),
    sw('notifyWebhookEnabled', '数据与报告', '关页通知 微信 server酱 webhook bark ntfy tz', '微信 / Webhook 关页通知',
      '新提醒（被雇、疲劳、断火）将通过 Server酱 / 企微 / PushPlus / Webhook 推送到手机。', '仅在 App / 浏览器开启时显示本地提醒（若服务端配了全局推送仍会生效）。'),
    text('notifyWebhookUrl', '数据与报告', 'Webhook 地址 url 微信 server酱 sendkey bark ntfy', 'Server酱 SendKey / Webhook 地址', {
      hint: 'Server酱可直接填 SendKey（SCT... / sctp...）或完整 .send 地址；也自动兼容企业微信机器人、PushPlus、Bark、ntfy',
      placeholder: 'SCT123456... 或 https://sctapi.ftqq.com/SCTxxx.send',
      visible: (d) => d.notifyWebhookEnabled,
    }),
  ];
}
