import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Power, Search, X } from 'lucide-react';
import { PetConfigDto, PetOverviewDto } from '../../api';
import { Button } from '../ui/Button';
import { ConfirmDialog } from '../ui/ConfirmDialog';
import { PetSheet } from './PetPrimitives';
import { buildCareerOptions } from './petUtils';
import {
  SettingChoiceRow,
  SettingNumberRow,
  SettingSwitchRow,
  SettingTextRow,
  SettingTimeRow,
} from './SettingsControls';

interface SettingItemDef {
  id: string;
  group: string;
  searchText: string;
  visible?: (d: PetConfigDto) => boolean;
  render: (d: PetConfigDto) => ReactNode;
}

const GROUPS = [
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

export function SettingsSheet({
  pet,
  onClose,
  onSave,
  saving,
  onRun,
  running,
  onPause,
  saveError,
  initialGroup,
  onInitialGroupConsumed,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  onSave: (cfg: PetConfigDto) => void;
  saving: boolean;
  onRun: () => void;
  running: boolean;
  onPause: (minutes: number) => void;
  saveError?: string;
  initialGroup?: string | null;
  onInitialGroupConsumed?: () => void;
}) {
  const [draft, setDraft] = useState<PetConfigDto>({ ...pet.config });
  const [searchTerm, setSearchTerm] = useState('');
  const [highlightedGroup, setHighlightedGroup] = useState<string | null>(null);
  const groupRefs = useRef<Record<string, HTMLElement | null>>({});
  const [riskConfirm, setRiskConfirm] = useState<{
    title: string;
    description: string;
    onConfirm: () => void;
  } | null>(null);
  const draftRef = useRef(draft);
  draftRef.current = draft;

  useEffect(() => {
    setDraft({ ...pet.config });
  }, [pet.config]);

  const highlightTimerRef = useRef<number | null>(null);
  const consumedRef = useRef(onInitialGroupConsumed);
  consumedRef.current = onInitialGroupConsumed;

  useEffect(() => {
    return () => {
      if (highlightTimerRef.current) window.clearTimeout(highlightTimerRef.current);
    };
  }, []);

  useEffect(() => {
    if (!initialGroup) return;
    const target = initialGroup;
    setSearchTerm('');
    setHighlightedGroup(target);
    const scrollTimer = window.setTimeout(() => {
      groupRefs.current[target]?.scrollIntoView({ behavior: 'smooth', block: 'start' });
      consumedRef.current?.();
    }, 60);
    if (highlightTimerRef.current) window.clearTimeout(highlightTimerRef.current);
    highlightTimerRef.current = window.setTimeout(() => {
      setHighlightedGroup((cur) => (cur === target ? null : cur));
    }, 2000);
    return () => {
      window.clearTimeout(scrollTimer);
    };
  }, [initialGroup]);

  const commit = (updater: (prev: PetConfigDto) => PetConfigDto) => {
    const next = updater(draftRef.current);
    draftRef.current = next;
    setDraft(next);
    onSave(next);
  };

  const set = <K extends keyof PetConfigDto>(key: K, value: PetConfigDto[K]) => {
    commit((d) => ({ ...d, [key]: value }));
  };

  const careerOptions = useMemo(
    () => buildCareerOptions(pet.catalog),
    [pet.catalog],
  );

  const items = useMemo<SettingItemDef[]>(
    () => [
      // 1. 托管与安全
      {
        id: 'enabled',
        group: '后台运行',
        searchText: '宠物托管 总开关 tg kg',
        render: (d) => (
          <SettingSwitchRow
            label="宠物托管"
            onHint="服务端按当前策略自动巡检并安排任务。"
            offHint="已暂停，调度器不会发送任何宠物协议包。"
            checked={d.enabled}
            onChange={(v) => set('enabled', v)}
          />
        ),
      },
      {
        id: 'quickPause',
        group: '后台运行',
        searchText: '临时暂停 远程暂停 恢复 zt hf',
        render: () => {
          const paused = pet.pausedUntilMs > Date.now();
          return (
            <div className="space-y-2 px-4 py-3">
              <div className="flex items-center justify-between gap-2">
                <div>
                  <div className="text-[14px] font-medium text-[var(--label-primary)]">临时暂停</div>
                  <div className="mt-0.5 text-[12px] text-[var(--label-secondary)]">
                    {paused ? '当前处于手动暂停中，到期后自动恢复。' : '需要手动操作 QQ 宠物时，可先暂停一段时间。'}
                  </div>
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

      // 2. 后台与节奏
      {
        id: 'nightPauseEnabled',
        group: '后台运行',
        searchText: '夜间暂停 休眠 yj zt',
        render: (d) => (
          <SettingSwitchRow
            label="夜间暂停"
            onHint="在设定的夜间时段（默认 1:30–6:30）不发任何请求：不派新活、不照顾、不轮询，到期的任务也先不结算。"
            offHint="夜间也照常跑。"
            checked={d.nightPauseEnabled}
            onChange={(v) => set('nightPauseEnabled', v)}
          />
        ),
      },
      {
        id: 'nightStartMin',
        group: '后台运行',
        searchText: '夜间暂停开始 时间 yj ks',
        visible: (d) => d.nightPauseEnabled,
        render: (d) => (
          <SettingTimeRow
            label="夜间暂停开始"
            hint="开始晚于结束就是跨过零点，比如 23:00 到 02:00。"
            minutes={d.nightStartMin ?? 90}
            onChange={(v) => set('nightStartMin', v)}
          />
        ),
      },
      {
        id: 'nightEndMin',
        group: '后台运行',
        searchText: '夜间暂停结束 时间 yj js',
        visible: (d) => d.nightPauseEnabled,
        render: (d) => (
          <SettingTimeRow
            label="夜间暂停结束"
            minutes={d.nightEndMin ?? 390}
            onChange={(v) => set('nightEndMin', v)}
          />
        ),
      },
      {
        id: 'idleRecheckSeconds',
        group: '后台运行',
        searchText: '巡检周期 空闲间隔 xj zq',
        render: (d) => (
          <SettingNumberRow
            label="空闲巡检周期"
            hint="无进行中任务时，每隔多久重新检查一次"
            value={d.idleRecheckSeconds}
            min={60}
            max={86400}
            unit="秒"
            presets={[180, 300, 600, 1200]}
            onChange={(v) => set('idleRecheckSeconds', v)}
          />
        ),
      },
      {
        id: 'taskGapSeconds',
        group: '干活',
        searchText: '全局任务间隔 结算间隔 短冒险间隔 节奏 rw dmx jg',
        render: (d) => (
          <SettingNumberRow
            label="任务间隔"
            hint="一件任务做完后隔几秒再开下一件（0 = 一件接一件不停；同步作为短冒险冷却）"
            value={d.taskGapSeconds}
            min={0}
            max={600}
            unit="秒"
            presets={[5, 10, 20, 30]}
            onChange={(v) => commit((prev) => ({ ...prev, taskGapSeconds: v, shortAdvGapSeconds: v }))}
          />
        ),
      },
      {
        id: 'settleGraceSeconds',
        group: '干活',
        searchText: '结算宽限 缓冲 js kx',
        render: (d) => (
          <SettingNumberRow
            label="结算等待"
            hint="任务时间到了之后，等几秒再去结算（0 = 到点马上结算）"
            value={d.settleGraceSeconds}
            min={0}
            max={120}
            unit="秒"
            presets={[5, 10, 15]}
            onChange={(v) => set('settleGraceSeconds', v)}
          />
        ),
      },
      {
        id: 'actionDelay',
        group: '后台运行',
        searchText: '动作间隔 延迟 毫秒 dz jg yc',
        render: (d) => (
          <SettingNumberRow
            label="单步动作最大延迟"
            hint={`最小 ${d.minActionDelayMs}ms · 随机抖动防风控`}
            value={d.maxActionDelayMs}
            min={0}
            max={60000}
            unit="ms"
            presets={[800, 1500, 3000]}
            onChange={(v) => set('maxActionDelayMs', v)}
          />
        ),
      },

      // 3. 干活策略
      {
        id: 'advMode',
        group: '干活',
        searchText: '运行模式 最优调度 只冒险 学习优先 打工优先 ms zy mx',
        render: (d) => (
          <SettingChoiceRow
            label="干活方式"
            value={d.advMode}
            options={[
              { value: 'auto', label: '最优调度', detail: '按自动目标算今天的最优安排，每做完一趟重新算。' },
              { value: 'only', label: '只冒险', detail: '不学习、不打工，只刷冒险；到顶后自动回退学工。' },
              { value: 'mix', label: '学习优先', detail: '旧逻辑，疲惫后转冒险。' },
              { value: 'work', label: '打工优先', detail: '旧逻辑，疲惫后转冒险。' },
            ]}
            onChange={(v) =>
              commit((prev) => ({
                ...prev,
                advMode: v,
                usePlanner: v === 'auto',
                workEnabled: v !== 'only',
                studyEnabled: v !== 'only',
                adventureEnabled: true,
              }))
            }
          />
        ),
      },
      {
        id: 'goal',
        group: '干活',
        searchText: '优先目标 金币 工分 属性 mb jb gf sx',
        visible: (d) => d.advMode === 'auto',
        render: (d) => (
          <SettingChoiceRow
            label="最优目标"
            value={d.goal}
            options={[
              { value: 'GOLD', label: '金币优先', detail: '今天以攒金币为主，冒险金币也算在内。' },
              { value: 'POINTS', label: '工分优先', detail: '今天以攒工分为主，但最终金币不能比早上少；按当时折扣算净亏钱的工不排。' },
              { value: 'ATTR', label: '属性优先', detail: '今天以练属性为主，但最终金币不能比早上少。' },
            ]}
            onChange={(v) => set('goal', v as PetConfigDto['goal'])}
          />
        ),
      },
      {
        id: 'balancedStudy',
        group: '干活',
        searchText: '均衡学习 轮转 力量 智力 魅力 jh xx lz',
        visible: (d) => d.advMode === 'auto' || d.advMode === 'mix',
        render: (d) => (
          <SettingSwitchRow
            label="均衡学习轮转"
            onHint="按 力量 → 智力 → 魅力 轮流排课，指针跨天保留。"
            offHint="按下方「主修属性」固定选课。"
            checked={d.balancedStudy}
            onChange={(v) => set('balancedStudy', v)}
          />
        ),
      },
      {
        id: 'studyAttr',
        group: '干活',
        searchText: '主修属性 力量 智力 魅力 sx ll zl ml',
        visible: (d) => !d.balancedStudy && (d.advMode === 'auto' || d.advMode === 'mix'),
        render: (d) => (
          <SettingChoiceRow
            label="主修属性"
            value={d.studyAttr}
            options={[
              { value: '', label: '任意', detail: '不限属性，按单课收益最高选择。' },
              { value: '力量', label: '力量', detail: '优先选择加力量的课程。' },
              { value: '智力', label: '智力', detail: '优先选择加智力的课程。' },
              { value: '魅力', label: '魅力', detail: '优先选择加魅力的课程。' },
            ]}
            onChange={(v) => set('studyAttr', v)}
          />
        ),
      },
      {
        id: 'studyBrake',
        group: '干活',
        searchText: '疲劳刹车 8小时 12小时 pl sc',
        visible: (d) => d.advMode === 'auto' && d.goal === 'ATTR',
        render: (d) => (
          <SettingChoiceRow
            label="学习停课线"
            value={d.studyBrake}
            options={[
              { value: 'none', label: '不设线', detail: '属性优先时打折也照上，属性总量最大。' },
              { value: 'no10', label: '一折时段停课', detail: '学工累计过 12 小时就停课，默认这挡。' },
              { value: 'full', label: '只在全额时段上课', detail: '学工累计过 8 小时就停课。' },
            ]}
            onChange={(v) => set('studyBrake', v)}
          />
        ),
      },
      {
        id: 'weatherGuard',
        group: '干活',
        searchText: '天气守卫 零金币 提前召回 tq sw',
        render: (d) => (
          <SettingSwitchRow
            label="天色不对自动召回"
            onHint="自动或排班派出的冒险刚出发就发现天色不对时，立刻召回重新出发。手动开的冒险不查。"
            offHint="天色不对的冒险也照常跑完。"
            checked={d.weatherGuard}
            onChange={(v) => set('weatherGuard', v)}
          />
        ),
      },
      {
        id: 'preferAdventureName',
        group: '干活',
        searchText: '指定冒险 名称 mx',
        visible: (d) => d.advMode === 'only' || (!d.workEnabled && !d.studyEnabled && d.adventureEnabled),
        render: (d) => (
          <SettingTextRow
            label="指定冒险名称"
            hint="留空由调度器自动选择；填名字后只刷匹配冒险"
            value={d.preferAdventureName}
            placeholder="留空自动选择"
            onChange={(v) => set('preferAdventureName', v)}
          />
        ),
      },
      {
        id: 'payTiredMinutes',
        group: '干活',
        searchText: '学工疲劳线 480 分钟 pl',
        render: (d) => (
          <SettingNumberRow
            label="学工疲劳阈值"
            hint="累计学习+打工达到该时长后触发疲劳提醒"
            value={d.payTiredMinutes}
            min={60}
            max={1440}
            unit="分"
            presets={[480, 720]}
            onChange={(v) => set('payTiredMinutes', v)}
          />
        ),
      },
      {
        id: 'encourageTimes',
        group: '干活',
        searchText: '鼓励次数 开启鼓励 任务鼓励 gl cs',
        render: (d) => (
          <SettingNumberRow
            label="学习/打工鼓励次数"
            hint="0 = 不自动鼓励；第 1 次在开工后立刻发，其余在进行中按间隔陆续补上（最多 10 次）"
            value={d.encourageEnabled ? d.encourageTimes : 0}
            min={0}
            max={10}
            unit="次"
            presets={[0, 1, 3]}
            onChange={(v) => commit((prev) => ({ ...prev, encourageTimes: v, encourageEnabled: v > 0 }))}
          />
        ),
      },
      {
        id: 'dailyCaps',
        group: '干活',
        searchText: '每日上限 打工 学习 冒险 sx dg xx mx',
        render: (d) => (
          <SettingNumberRow
            label="每日打工次数上限"
            hint={`学习上限 ${d.maxStudyPerDay || '不限'} · 冒险上限 ${d.maxAdventurePerDay || '不限'}`}
            value={d.maxWorkPerDay}
            min={0}
            max={500}
            unit="次"
            unlimitedValue={0}
            presets={[10, 20, 40]}
            onChange={(v) => set('maxWorkPerDay', v)}
          />
        ),
      },
      {
        id: 'pageRulesGate',
        group: '干活',
        searchText: '页面规则门禁 道具 mj dj',
        render: (d) => (
          <SettingSwitchRow
            label="开工前走页面门禁"
            onHint="派活前先走与官方页面一致的校验流程，更稳妥。"
            offHint="直接发开工协议，减少额外读包。"
            checked={d.pageRulesGate}
            onChange={(v) => set('pageRulesGate', v)}
          />
        ),
      },
      {
        id: 'preferCareerType',
        group: '干活',
        searchText: '优先职业 打工职业 zy dg',
        visible: (d) => d.advMode !== 'only',
        render: (d) => (
          <SettingChoiceRow
            label="优先打工职业"
            value={String(d.preferCareerType || 0)}
            options={careerOptions}
            onChange={(v) => set('preferCareerType', Number(v))}
          />
        ),
      },
      {
        id: 'careerProbeLimit',
        group: '干活',
        searchText: '职业探测数量 扫描 zy tc',
        visible: (d) => d.advMode !== 'only',
        render: (d) => (
          <SettingNumberRow
            label="职业目录探测数"
            hint="每轮最多扫描几个已解锁职业的岗位（越大越全但读包越多）"
            value={d.careerProbeLimit}
            min={1}
            max={20}
            unit="个"
            presets={[3, 5, 8, 12]}
            onChange={(v) => set('careerProbeLimit', v)}
          />
        ),
      },
      {
        id: 'adventureEvGoldHint',
        group: '干活',
        searchText: '冒险单趟金币参考值 mx jb',
        render: (d) => (
          <SettingNumberRow
            label="冒险期望金币提示"
            hint="目录未标明冒险金币且尚无学习样本时的默认单趟估值"
            value={d.adventureEvGoldHint}
            min={0}
            max={5000}
            unit="币"
            presets={[0, 15, 30, 50]}
            onChange={(v) => set('adventureEvGoldHint', v)}
          />
        ),
      },
      {
        id: 'workItemEnabled',
        group: '干活',
        searchText: '打工使用道具 自动使用任务道具 dg dj',
        render: (d) => (
          <SettingSwitchRow
            label="打工自动用加成道具"
            onHint="每趟打工开始后自动用一瓶打工加成道具（元气美式/波波奶茶等，每杯 +500 金币）；背包里没有就跳过。"
            offHint="不自动喝。"
            checked={d.workItemEnabled || d.useTaskItems}
            onChange={(v) =>
              commit((prev) => ({
                ...prev,
                workItemEnabled: v,
                studyItemEnabled: prev.studyItemEnabled || prev.useTaskItems,
                useTaskItems: false,
              }))
            }
          />
        ),
      },
      {
        id: 'studyItemEnabled',
        group: '干活',
        searchText: '学习使用道具 自动使用任务道具 xx dj',
        render: (d) => (
          <SettingSwitchRow
            label="学习自动用加成道具"
            onHint="每趟学习开始后自动用一瓶学习加成道具（高钙奶/咕噜酸奶等，每杯 +1 属性）；每趟限 1 杯，背包里没有就跳过。"
            offHint="不自动喝。"
            checked={d.studyItemEnabled || d.useTaskItems}
            onChange={(v) =>
              commit((prev) => ({
                ...prev,
                studyItemEnabled: v,
                workItemEnabled: prev.workItemEnabled || prev.useTaskItems,
                useTaskItems: false,
              }))
            }
          />
        ),
      },

      // 4. 金币与雇佣
      {
        id: 'reserveGold',
        group: '金币与雇佣',
        searchText: '预留金币 底线 yl jb',
        render: (d) => (
          <SettingNumberRow
            label="金币底线"
            hint="交学费后至少还剩这么多金币（0 = 不留底，能花就花）"
            value={d.reserveGold}
            min={0}
            max={999999}
            unit="币"
            presets={[0, 500, 2000, 5000]}
            onChange={(v) => set('reserveGold', v)}
          />
        ),
      },
      {
        id: 'dailySpendCapGold',
        group: '金币与雇佣',
        searchText: '每日支出上限 预算 zc ys',
        render: (d) => (
          <SettingNumberRow
            label="每日模块支出上限"
            hint="今日补给与学费累计支出达到上限后停止花费金币"
            value={d.dailySpendCapGold}
            min={0}
            max={999999}
            unit="币"
            presets={[500, 1500, 3000, 5000]}
            onChange={(v) => set('dailySpendCapGold', v)}
          />
        ),
      },
      {
        id: 'attrLossBudget',
        group: '金币与雇佣',
        searchText: '属性模式允许亏损预算 sx ks ys',
        visible: (d) => d.advMode === 'auto' && d.goal === 'ATTR',
        render: (d) => (
          <SettingNumberRow
            label="今日可亏金币"
            hint="属性优先时，今天最多净花这么多金币上课，不为了保住金币先去赚钱（0 = 一分不亏）"
            value={d.attrLossBudget}
            min={0}
            max={999999}
            unit="币"
            presets={[0, 500, 1500]}
            onChange={(v) => set('attrLossBudget', v)}
          />
        ),
      },
      {
        id: 'autoHireFriend',
        group: '金币与雇佣',
        searchText: '自动雇佣好友打工 gy hy',
        render: (d) => (
          <SettingSwitchRow
            label="开工雇佣好友"
            onHint="开工时雇佣一个好友，优先挑加成最高的，不能雇就换下一个。"
            offHint="只干自己的。"
            checked={d.autoHireFriend}
            onChange={(v) => set('autoHireFriend', v)}
          />
        ),
      },
      {
        id: 'hireMaxPerDay',
        group: '金币与雇佣',
        searchText: '每日雇佣上限 gy sx',
        visible: (d) => d.autoHireFriend,
        render: (d) => (
          <SettingNumberRow
            label="每天最多雇几次"
            value={d.hireMaxPerDay}
            min={0}
            max={100}
            unit="次"
            unlimitedValue={0}
            presets={[3, 5, 10]}
            onChange={(v) => set('hireMaxPerDay', v)}
          />
        ),
      },
      {
        id: 'hireProbeLimit',
        group: '金币与雇佣',
        searchText: '雇佣探测人数 gy tc',
        visible: (d) => d.autoHireFriend,
        render: (d) => (
          <SettingNumberRow
            label="单轮雇佣探测人数"
            hint="每次打工前最多探测几位好友的可雇状态"
            value={d.hireProbeLimit}
            min={1}
            max={20}
            unit="人"
            presets={[3, 5, 8]}
            onChange={(v) => set('hireProbeLimit', v)}
          />
        ),
      },
      {
        id: 'hireListMode',
        group: '金币与雇佣',
        searchText: '雇佣名单 模式 白名单 黑名单 gy md',
        visible: (d) => d.autoHireFriend,
        render: (d) => (
          <SettingChoiceRow
            label="雇佣名单模式"
            value={d.hireListMode}
            options={[
              { value: 'wl', label: '白名单', detail: '只从名单内好友挑人雇佣（空名单=不限）。' },
              { value: 'bl', label: '黑名单', detail: '排除名单内好友，其余均可雇佣。' },
            ]}
            onChange={(v) => set('hireListMode', v)}
          />
        ),
      },
      {
        id: 'hireList',
        group: '金币与雇佣',
        searchText: '雇佣名单 QQ号 gy md',
        visible: (d) => d.autoHireFriend,
        render: (d) => (
          <SettingTextRow
            label="雇佣名单 QQ 号"
            hint="多个 QQ 号用英文逗号分隔，留空表示不限"
            value={(d.hireList ?? []).join(',')}
            placeholder="例如 123456,789012"
            onChange={(v) =>
              set(
                'hireList',
                v
                  .split(/[,\s]+/)
                  .map((x) => x.trim())
                  .filter(Boolean),
              )
            }
          />
        ),
      },

      // 5. 被好友雇走
      {
        id: 'recallEnabled',
        group: '被好友雇走',
        searchText: '被雇自动召回 zh gz',
        render: (d) => (
          <SettingSwitchRow
            label="被雇走时自动召回"
            onHint="确认被好友雇走后，进度到 71% 自动叫回来：拿满基础工资和 75% 分成，干完不召回只拿 10% 分成。"
            offHint="不召回，让它干完。"
            checked={d.recallEnabled}
            onChange={(v) => set('recallEnabled', v)}
          />
        ),
      },
      {
        id: 'recallMode',
        group: '被好友雇走',
        searchText: '召回时机 立刻召回 高分成 zh sj',
        visible: (d) => d.recallEnabled,
        render: (d) => (
          <SettingChoiceRow
            label="什么时候召回"
            value={d.recallMode}
            options={[
              { value: 'best_split', label: '拿到大头再召回', detail: '进度过 71% 时召回，分成最多。' },
              { value: 'immediate', label: '立刻召回', detail: '一发现就叫回来。' },
            ]}
            onChange={(v) => set('recallMode', v)}
          />
        ),
      },
      {
        id: 'recallAtProgress',
        group: '被好友雇走',
        searchText: '召回进度 比例 zh jd bl',
        visible: (d) => d.recallEnabled && d.recallMode !== 'immediate',
        render: (d) => (
          <SettingNumberRow
            label="召回进度阈值"
            hint="进度达到该比例时触发召回（如 0.71 = 71%）"
            value={d.recallAtProgress}
            min={0.1}
            max={0.99}
            step={0.01}
            presets={[0.5, 0.71, 0.85]}
            onChange={(v) => set('recallAtProgress', v)}
          />
        ),
      },
      {
        id: 'recallExternalOn',
        group: '被好友雇走',
        searchText: '外部打工直接召回 wb dg zh',
        visible: (d) => d.recallEnabled,
        render: (d) => (
          <SettingSwitchRow
            label="增强识别"
            onHint="认不出是不是被雇走时也直接按上面的时机召回，不再核对通知。包括你在 QQ 里亲手开的工，它会被中途叫回、按当时进度结算。"
            offHint="只处理确认被好友雇走的打工，亲手开的不动。"
            checked={d.recallExternalOn}
            onChange={(v) => {
              if (v) {
                setRiskConfirm({
                  title: '确认开启外部打工召回？',
                  description:
                    '开启后，任何不是本模块发起的打工（包括你在手机 QQ 上手动开的打工）达到进度后都可能被召回。',
                  onConfirm: () => {
                    setRiskConfirm(null);
                    set('recallExternalOn', true);
                  },
                });
              } else {
                set('recallExternalOn', false);
              }
            }}
          />
        ),
      },
      {
        id: 'hiredPollEnabled',
        group: '被好友雇走',
        searchText: '被雇通知轮询 提醒 gz tz',
        render: (d) => (
          <SettingSwitchRow
            label="检查是否被雇佣"
            onHint="每 10 分钟看一眼 QQ 宠物的消息，找“雇佣了你”的通知。"
            offHint="不看。认不出被雇佣，自动召回和提醒都不会生效。"
            checked={d.hiredPollEnabled}
            onChange={(v) => set('hiredPollEnabled', v)}
          />
        ),
      },
      {
        id: 'hireAlertOn',
        group: '被好友雇走',
        searchText: '被雇站内提醒 gz tx',
        render: (d) => (
          <SettingSwitchRow
            label="被雇佣时提醒"
            onHint="确认被好友雇走、进度到 71% 时发通知提醒你去召回，自动召回开着时不提醒。"
            offHint="不提醒。"
            checked={d.hireAlertOn}
            onChange={(v) => set('hireAlertOn', v)}
          />
        ),
      },
      {
        id: 'settleClaimOn',
        group: '数据与报告',
        searchText: '到期主动结算 action 1000 js',
        render: (d) => (
          <SettingSwitchRow
            label="到期发领奖"
            onHint="到点像在 QQ 页面里一样点一下领奖。"
            offHint="不点，等服务器到点自己结算。"
            checked={d.settleClaimOn}
            onChange={(v) => set('settleClaimOn', v)}
          />
        ),
      },
      {
        id: 'windowWrapUpMinutes',
        group: '后台运行',
        searchText: '出窗收尾 提前分钟 sw ck',
        render: (d) => (
          <SettingNumberRow
            label="出窗前收尾提前量"
            hint="临近在线窗口结束前仅处理照顾与被雇打工收尾（不打断自家任务）"
            value={d.windowWrapUpMinutes}
            min={0}
            max={60}
            unit="分"
            presets={[0, 5, 10, 15]}
            onChange={(v) => set('windowWrapUpMinutes', v)}
          />
        ),
      },

      // 6. 照顾与补给
      {
        id: 'careEnabled',
        group: '照顾与补给',
        searchText: '自动照顾 喂食 洗澡 zg ws xz',
        render: (d) => (
          <SettingSwitchRow
            label="自动照顾宠物"
            onHint="体力或清洁低于阈值时自动喂食/洗澡并在需要时补货。"
            offHint="不自动喂食或洗澡。"
            checked={d.careEnabled}
            onChange={(v) => set('careEnabled', v)}
          />
        ),
      },
      {
        id: 'feedThreshold',
        group: '照顾与补给',
        searchText: '体力阈值 喂食 tl yz',
        visible: (d) => d.careEnabled,
        render: (d) => (
          <SettingNumberRow
            label="体力低于多少就喂"
            value={d.feedThreshold}
            min={1}
            max={99}
            presets={[40, 60, 75]}
            onChange={(v) => set('feedThreshold', v)}
          />
        ),
      },
      {
        id: 'cleanThreshold',
        group: '照顾与补给',
        searchText: '清洁阈值 洗澡 qj yz',
        visible: (d) => d.careEnabled,
        render: (d) => (
          <SettingNumberRow
            label="清洁低于多少就洗"
            value={d.cleanThreshold}
            min={1}
            max={99}
            presets={[40, 60, 75]}
            onChange={(v) => set('cleanThreshold', v)}
          />
        ),
      },
      {
        id: 'autoBuyFood',
        group: '照顾与补给',
        searchText: '自动买饼干 补货 bg bh',
        visible: (d) => d.careEnabled,
        render: (d) => (
          <SettingSwitchRow
            label="缺粮自动买饼干"
            onHint={`库存不足时按 ${d.foodRestock} 个补货（受当日支出上限保护，不被预留金币锁死）。`}
            offHint="仅消耗背包已有食物，不花金币购买。"
            checked={d.autoBuyFood}
            onChange={(v) => set('autoBuyFood', v)}
          />
        ),
      },
      {
        id: 'autoBuyBath',
        group: '照顾与补给',
        searchText: '自动买香皂 补货 xz bh',
        visible: (d) => d.careEnabled,
        render: (d) => (
          <SettingSwitchRow
            label="缺浴品自动买香皂"
            onHint={`库存不足时按 ${d.bathRestock} 个补货（受当日支出上限保护，不被预留金币锁死）。`}
            offHint="仅消耗背包已有洗浴用品，不花金币购买。"
            checked={d.autoBuyBath}
            onChange={(v) => set('autoBuyBath', v)}
          />
        ),
      },

      // 7. 每日白捡
      {
        id: 'feedFull',
        group: '照顾与补给',
        searchText: '喂到满 体力满 ws m',
        visible: (d) => d.careEnabled,
        render: (d) => (
          <SettingSwitchRow
            label="饱食不足马上喂"
            onHint="照顾检查时只要饱食没满就喂到满，不等低于体力地板。"
            offHint="体力低于地板了才喂（默认）。"
            checked={d.feedFull}
            onChange={(v) => set('feedFull', v)}
          />
        ),
      },
      {
        id: 'maxCareActionsPerCycle',
        group: '照顾与补给',
        searchText: '单轮最多照顾次数 zg cs',
        visible: (d) => d.careEnabled,
        render: (d) => (
          <SettingNumberRow
            label="单轮最多照顾次数"
            value={d.maxCareActionsPerCycle}
            min={1}
            max={30}
            unit="次"
            presets={[10, 20, 30]}
            onChange={(v) => set('maxCareActionsPerCycle', v)}
          />
        ),
      },
      {
        id: 'biscuitPrice',
        group: '照顾与补给',
        searchText: '饼干单价 成本 bg jg',
        visible: (d) => d.careEnabled,
        render: (d) => (
          <SettingNumberRow
            label="饼干单价"
            hint="最优调度按此单价核算每块饼干的补给账"
            value={d.biscuitPrice}
            min={0}
            max={500}
            unit="币"
            presets={[5, 10, 20]}
            onChange={(v) => set('biscuitPrice', v)}
          />
        ),
      },
      {
        id: 'soapPrice',
        group: '照顾与补给',
        searchText: '香皂单价 成本 xz jg',
        visible: (d) => d.careEnabled,
        render: (d) => (
          <SettingNumberRow
            label="香皂片单价"
            hint="最优调度按此单价核算每片香皂的补给账"
            value={d.soapPrice}
            min={0}
            max={500}
            unit="币"
            presets={[2, 5, 10]}
            onChange={(v) => set('soapPrice', v)}
          />
        ),
      },
      {
        id: 'checkinEnabled',
        group: '每日白捡',
        searchText: '每日签到 领食物 qd',
        render: (d) => (
          <SettingSwitchRow
            label="每日签到领食物"
            onHint="每天领一次签到送的饼干。"
            offHint="不自动领。"
            checked={d.checkinEnabled}
            onChange={(v) => set('checkinEnabled', v)}
          />
        ),
      },
      {
        id: 'mailEnabled',
        group: '每日白捡',
        searchText: '一键领信箱 邮件 xx yj',
        render: (d) => (
          <SettingSwitchRow
            label="信箱一键领取"
            onHint="每 6 小时一键领一次信箱奖励；没有可领的就跳过。"
            offHint="不自动领。"
            checked={d.mailEnabled}
            onChange={(v) => set('mailEnabled', v)}
          />
        ),
      },
      {
        id: 'dailyItemEnabled',
        group: '每日白捡',
        searchText: '每日免费道具 mf dj',
        render: (d) => (
          <SettingSwitchRow
            label="每日领学习道具"
            onHint="每天领一次免费学习道具（高钙奶 ×1，出门学习可用）；已经领过会跳过。"
            offHint="不自动领。"
            checked={d.dailyItemEnabled}
            onChange={(v) => set('dailyItemEnabled', v)}
          />
        ),
      },
      {
        id: 'coinBagEnabled',
        group: '每日白捡',
        searchText: '自动领金币袋 jbd',
        render: (d) => (
          <SettingSwitchRow
            label="自动领福袋"
            onHint={`每 ${d.coinBagEveryMin} 分钟检查一次，${d.coinBagMaxPerDay < 0 ? '每日不限次数' : `每日上限 ${d.coinBagMaxPerDay} 次`}。`}
            offHint="不领福袋。"
            checked={d.coinBagEnabled}
            onChange={(v) => set('coinBagEnabled', v)}
          />
        ),
      },
      {
        id: 'coinBagEveryMin',
        group: '每日白捡',
        searchText: '金币袋探测间隔 扫描间隔 jbd jg',
        visible: (d) => d.coinBagEnabled,
        render: (d) => (
          <SettingNumberRow
            label="福袋扫描间隔"
            hint="每隔多少分钟扫描一次自己名下与好友头像上的福袋（默认 5 分钟）"
            value={d.coinBagEveryMin}
            min={1}
            max={60}
            unit="分钟"
            presets={[1, 3, 5, 10]}
            onChange={(v) => set('coinBagEveryMin', v)}
          />
        ),
      },
      {
        id: 'coinBagMaxPerDay',
        group: '每日白捡',
        searchText: '金币袋每日上限 jbd sx',
        visible: (d) => d.coinBagEnabled,
        render: (d) => (
          <SettingNumberRow
            label="每天最多领福袋"
            hint="-1 表示不限次数（默认）；正数限制每天最多领几个"
            value={d.coinBagMaxPerDay}
            min={-1}
            max={50}
            unit="次"
            presets={[-1, 3, 5, 10]}
            onChange={(v) => set('coinBagMaxPerDay', v)}
          />
        ),
      },
      {
        id: 'vipGiftEnabled',
        group: '每日白捡',
        searchText: 'VIP 礼包 svip',
        render: (d) => (
          <SettingSwitchRow
            label="每日领 SVIP 礼包"
            onHint="每天自动领取 SVIP 每日礼包（点券、饼干等）；不是 SVIP 或今天已领过会跳过。"
            offHint="不自动领取。"
            checked={d.vipGiftEnabled}
            onChange={(v) => set('vipGiftEnabled', v)}
          />
        ),
      },
      {
        id: 'diaryLikeEnabled',
        group: '每日白捡',
        searchText: '日记点赞 rj dz',
        render: (d) => (
          <SettingSwitchRow
            label="日记点赞"
            onHint={`每天自动给最近 ${d.diaryLikeTailDays} 天的日记点赞。`}
            offHint="不自动点赞日记。"
            checked={d.diaryLikeEnabled}
            onChange={(v) => set('diaryLikeEnabled', v)}
          />
        ),
      },
      {
        id: 'diaryLikeTailDays',
        group: '每日白捡',
        searchText: '日记点赞天数 rj ts',
        visible: (d) => d.diaryLikeEnabled,
        render: (d) => (
          <SettingNumberRow
            label="点赞最近天数"
            value={d.diaryLikeTailDays}
            min={1}
            max={30}
            unit="天"
            presets={[3, 7, 14]}
            onChange={(v) => set('diaryLikeTailDays', v)}
          />
        ),
      },

      // 8. 火花
      {
        id: 'sparkEnabled',
        group: '火花',
        searchText: '火花自动互踩 hh hc',
        render: (d) => (
          <SettingSwitchRow
            label="每天自动踩好友"
            onHint="每天踩所有 QQ 宠物好友各一次，火花名单里排除的人除外（白名单模式只踩名单里的人）。"
            offHint="不自动踩好友。"
            checked={d.sparkEnabled}
            onChange={(v) => set('sparkEnabled', v)}
          />
        ),
      },
      {
        id: 'sparkReturnEnabled',
        group: '火花',
        searchText: '火花回踩非好友访客 hh hc fk',
        visible: (d) => d.sparkEnabled,
        render: (d) => (
          <SettingSwitchRow
            label="回踩访客"
            onHint="非好友访客踩了你，就自动回踩一次，每人每天一次，火花名单排除的人不算。"
            offHint="不回踩非好友访客。"
            checked={d.sparkReturnEnabled}
            onChange={(v) => set('sparkReturnEnabled', v)}
          />
        ),
      },
      {
        id: 'sparkPerRound',
        group: '火花',
        searchText: '火花每轮人数 hh ml',
        visible: (d) => d.sparkEnabled,
        render: (d) => (
          <SettingNumberRow
            label="每轮最多踩几人"
            value={d.sparkPerRound}
            min={1}
            max={50}
            unit="人"
            presets={[3, 5, 10]}
            onChange={(v) => set('sparkPerRound', v)}
          />
        ),
      },
      {
        id: 'sparkMaxPerDay',
        group: '火花',
        searchText: '火花每日上限 hh sx',
        visible: (d) => d.sparkEnabled,
        render: (d) => (
          <SettingNumberRow
            label="每天最多踩"
            value={d.sparkMaxPerDay}
            min={0}
            max={500}
            unit="人"
            unlimitedValue={0}
            presets={[20, 50, 100]}
            onChange={(v) => set('sparkMaxPerDay', v)}
          />
        ),
      },
      {
        id: 'sparkRemindOn',
        group: '火花',
        searchText: '断火提醒 今晚提醒 hh dh tx',
        visible: (d) => d.sparkEnabled,
        render: (d) => (
          <SettingSwitchRow
            label="火花快清零提醒"
            onHint="火花在“待重燃”里断了 5 天时提醒，连续 7 天不互踩就清零。与“今晚熄灭”分开提醒。"
            offHint="不提醒。"
            checked={d.sparkRemindOn}
            onChange={(v) => set('sparkRemindOn', v)}
          />
        ),
      },
      {
        id: 'sparkTonightOn',
        group: '火花',
        searchText: '今晚断火提醒 时间 hh jw tx',
        visible: (d) => d.sparkEnabled,
        render: (d) => (
          <SettingSwitchRow
            label="今晚熄灭提醒"
            onHint="到提醒时间还有在燃的好友今天没互踩完，就提醒一次：过了 24 点火花会熄灭、进入待重燃。互踩完自动撤。"
            offHint="不提醒。"
            checked={d.sparkTonightOn}
            onChange={(v) => set('sparkTonightOn', v)}
          />
        ),
      },
      {
        id: 'sparkTonightAtMin',
        group: '火花',
        searchText: '晚间提醒时间 hh sj',
        visible: (d) => d.sparkEnabled && d.sparkTonightOn,
        render: (d) => (
          <SettingTimeRow
            label="晚间提醒时间"
            minutes={d.sparkTonightAtMin ?? 1260}
            onChange={(v) => set('sparkTonightAtMin', v)}
          />
        ),
      },

      // 9. PK
      {
        id: 'pkEnabled',
        group: 'PK',
        searchText: '自动 PK 对战 pk dz',
        render: (d) => (
          <SettingSwitchRow
            label="任务中顺带 PK"
            onHint="主任务进行时顺手挑比自己弱的好友 PK。"
            offHint="不 PK。"
            checked={d.pkEnabled}
            onChange={(v) => set('pkEnabled', v)}
          />
        ),
      },
      {
        id: 'pkBlacklistOnLoss',
        group: 'PK',
        searchText: 'PK 输了拉黑 pk lh',
        visible: (d) => d.pkEnabled,
        render: (d) => (
          <SettingSwitchRow
            label="PK 输了拉黑对方"
            onHint="PK 输了就把对方排除出互动，之后不再和他 PK（可在诊断页解除）。"
            offHint="PK 输了也不处理，还能再和他打。"
            checked={d.pkBlacklistOnLoss}
            onChange={(v) => set('pkBlacklistOnLoss', v)}
          />
        ),
      },
      {
        id: 'pkMaxPerDay',
        group: 'PK',
        searchText: 'PK 每日上限 pk sx',
        visible: (d) => d.pkEnabled,
        render: (d) => (
          <SettingNumberRow
            label="每天最多 PK"
            value={d.pkMaxPerDay}
            min={1}
            max={50}
            unit="场"
            presets={[3, 5, 10]}
            onChange={(v) => set('pkMaxPerDay', v)}
          />
        ),
      },
      {
        id: 'pkChancePercent',
        group: 'PK',
        searchText: 'PK 触发概率 pk gl',
        visible: (d) => d.pkEnabled,
        render: (d) => (
          <SettingNumberRow
            label="单轮触发概率"
            value={d.pkChancePercent}
            min={1}
            max={100}
            unit="%"
            presets={[15, 30, 50, 100]}
            onChange={(v) => set('pkChancePercent', v)}
          />
        ),
      },
      {
        id: 'pkMarginPct',
        group: 'PK',
        searchText: 'PK 战力比例 门槛 pk zl',
        visible: (d) => d.pkEnabled,
        render: (d) => (
          <SettingNumberRow
            label="只挑多弱的对手"
            hint="对手战力不超过我的该百分比（默认 85%）"
            value={d.pkMarginPct}
            min={10}
            max={200}
            unit="%"
            presets={[70, 85, 95]}
            onChange={(v) => set('pkMarginPct', v)}
          />
        ),
      },

      // 10. 帮好友照顾
      {
        id: 'friendCareEnabled',
        group: '帮好友照顾',
        searchText: '帮好友照顾 代喂 代洗 hy zg dw dx',
        render: (d) => (
          <SettingSwitchRow
            label="替好友喂食洗澡"
            onHint="好友饿了脏了，用你自己的饼干和香皂帮一把。"
            offHint="只照顾自己的宠物。"
            checked={d.friendCareEnabled}
            onChange={(v) => set('friendCareEnabled', v)}
          />
        ),
      },
      {
        id: 'friendCareFloor',
        group: '帮好友照顾',
        searchText: '代照顾触发线 hy zg',
        visible: (d) => d.friendCareEnabled,
        render: (d) => (
          <SettingNumberRow
            label="好友低于多少才帮"
            value={d.friendCareFloor}
            min={1}
            max={99}
            presets={[40, 60, 80]}
            onChange={(v) => set('friendCareFloor', v)}
          />
        ),
      },
      {
        id: 'friendCareMaxPerDay',
        group: '帮好友照顾',
        searchText: '代照顾每日上限 hy zg sx',
        visible: (d) => d.friendCareEnabled,
        render: (d) => (
          <SettingNumberRow
            label="每天最多帮几次"
            value={d.friendCareMaxPerDay}
            min={1}
            max={100}
            unit="次"
            presets={[5, 10, 20]}
            onChange={(v) => set('friendCareMaxPerDay', v)}
          />
        ),
      },
      {
        id: 'friendOneClickEnabled',
        group: '帮好友照顾',
        searchText: '好友一键照顾 yj zg',
        visible: (d) => d.friendCareEnabled,
        render: (d) => (
          <SettingSwitchRow
            label="好友一键照顾"
            onHint={`优先使用一键照顾（每日上限 ${d.friendOneClickMaxPerDay} 次）。`}
            offHint="不用一键照顾。"
            checked={d.friendOneClickEnabled}
            onChange={(v) => set('friendOneClickEnabled', v)}
          />
        ),
      },

      // 11. 好友互动与名单
      {
        id: 'feedPushEnabled',
        group: '帮好友照顾',
        searchText: '代照顾发送推送 ts',
        visible: (d) => d.friendCareEnabled,
        render: (d) => (
          <SettingSwitchRow
            label="喂完告诉对方"
            onHint="替好友喂完，给对方发一条“我喂了你的宠物”，和在 QQ 里亲手喂一样。"
            offHint="悄悄喂，对方收不到通知。"
            checked={d.feedPushEnabled}
            onChange={(v) => set('feedPushEnabled', v)}
          />
        ),
      },
      {
        id: 'friendEnabled',
        group: '好友名单',
        searchText: '好友互动 串门 踩踩 摸摸 hy hd cm',
        render: (d) => (
          <SettingSwitchRow
            label="自动好友互动"
            onHint="按设定间隔自动访问好友、踩踩、摸摸并领福袋。"
            offHint="关闭自动好友写包互动（默认安全姿态）。"
            checked={d.friendEnabled}
            onChange={(v) => set('friendEnabled', v)}
          />
        ),
      },
      {
        id: 'friendIntervalMinutes',
        group: '好友名单',
        searchText: '好友互动间隔 hy jg',
        visible: (d) => d.friendEnabled,
        render: (d) => (
          <SettingNumberRow
            label="互动间隔"
            value={d.friendIntervalMinutes}
            min={5}
            max={1440}
            unit="分"
            presets={[30, 60, 120]}
            onChange={(v) => set('friendIntervalMinutes', v)}
          />
        ),
      },
      {
        id: 'friendListMode',
        group: '好友名单',
        searchText: '互动名单 模式 白名单 黑名单 hy md',
        visible: (d) => d.friendEnabled,
        render: (d) => (
          <SettingChoiceRow
            label="互动名单模式"
            value={d.friendListMode}
            options={[
              { value: 'bl', label: '黑名单', detail: '排除名单内好友，其余均正常互动。' },
              { value: 'wl', label: '白名单', detail: '只与名单内好友互动（空名单=不限）。' },
            ]}
            onChange={(v) => set('friendListMode', v)}
          />
        ),
      },
      {
        id: 'friendList',
        group: '好友名单',
        searchText: '互动名单 QQ号 hy md',
        visible: (d) => d.friendEnabled,
        render: (d) => (
          <SettingTextRow
            label="互动名单 QQ 号"
            hint="多个 QQ 号用英文逗号分隔"
            value={(d.friendList ?? []).join(',')}
            placeholder="例如 123456,789012"
            onChange={(v) =>
              set(
                'friendList',
                v
                  .split(/[,\s]+/)
                  .map((x) => x.trim())
                  .filter(Boolean),
              )
            }
          />
        ),
      },
      {
        id: 'friendMaxPerCycle',
        group: '好友名单',
        searchText: '单轮最多互动人数 hy sx',
        visible: (d) => d.friendEnabled,
        render: (d) => (
          <SettingNumberRow
            label="单轮最多互动好友"
            value={d.friendMaxPerCycle}
            min={1}
            max={50}
            unit="人"
            presets={[3, 5, 10]}
            onChange={(v) => set('friendMaxPerCycle', v)}
          />
        ),
      },
      {
        id: 'friendVisit',
        group: '好友名单',
        searchText: '好友串门 访问 hy cm',
        visible: (d) => d.friendEnabled,
        render: (d) => (
          <SettingSwitchRow
            label="好友串门访问"
            onHint="互动时访问好友空间并顺手领福袋。"
            offHint="跳过串门访问。"
            checked={d.friendVisit}
            onChange={(v) => set('friendVisit', v)}
          />
        ),
      },
      {
        id: 'friendPoke',
        group: '好友名单',
        searchText: '好友踩踩 hy cc',
        visible: (d) => d.friendEnabled,
        render: (d) => (
          <SettingSwitchRow
            label="给好友踩一踩"
            onHint="互动时执行踩踩动作。"
            offHint="跳过踩踩。"
            checked={d.friendPoke}
            onChange={(v) => set('friendPoke', v)}
          />
        ),
      },
      {
        id: 'friendPat',
        group: '火花',
        searchText: '好友摸摸 独立摸好友 hy mm',
        render: (d) => (
          <SettingSwitchRow
            label="自动摸好友"
            onHint="每天把好友的宠物各摸一次，好友心情 +2；火花名单排除的人不摸（不依赖上方「自动好友互动」开关）。"
            offHint="不自动摸。"
            checked={d.friendPat}
            onChange={(v) => set('friendPat', v)}
          />
        ),
      },
      {
        id: 'patSparkOnly',
        group: '火花',
        searchText: '只摸有火花好友 mm hh',
        visible: (d) => d.friendPat,
        render: (d) => (
          <SettingSwitchRow
            label="只摸有火花的好友"
            onHint="只摸火花列表里的好友，普通好友不摸。"
            offHint="所有好友都摸。"
            checked={d.patSparkOnly}
            onChange={(v) => set('patSparkOnly', v)}
          />
        ),
      },
      {
        id: 'likeBackEnabled',
        group: '好友名单',
        searchText: '自动回踩 访客 hc fk',
        visible: (d) => d.friendEnabled,
        render: (d) => (
          <SettingSwitchRow
            label="自动回踩来访好友"
            onHint="对今天来踩过你的好友自动回踩。"
            offHint="不自动回踩来访记录。"
            checked={d.likeBackEnabled}
            onChange={(v) => set('likeBackEnabled', v)}
          />
        ),
      },
      {
        id: 'friendRosterRefreshMinutes',
        group: '好友名单',
        searchText: '好友池缓存 刷新间隔 hy hc sx',
        render: (d) => (
          <SettingNumberRow
            label="好友池缓存刷新间隔"
            hint="设为 0 表示仅手动刷新，不自动拉取好友池"
            value={d.friendRosterRefreshMinutes}
            min={0}
            max={10080}
            unit="分"
            presets={[0, 180, 360, 720]}
            onChange={(v) => set('friendRosterRefreshMinutes', v)}
          />
        ),
      },

      // 12. 数据与通知
      {
        id: 'learnRewardsOn',
        group: '数据与报告',
        searchText: '收益学习 自动补价 sy xx',
        render: (d) => (
          <SettingSwitchRow
            label="用实收校准收益"
            onHint="目录不报金币的岗位，用它过去真实拿到的金币参与比价。"
            offHint="只按目录上的数字比价。"
            checked={d.learnRewardsOn}
            onChange={(v) => set('learnRewardsOn', v)}
          />
        ),
      },
      {
        id: 'progressOn',
        group: '数据与报告',
        searchText: '读取任务进度叙事 jd xs',
        render: (d) => (
          <SettingSwitchRow
            label="实时任务叙事"
            onHint="主页显示宠物此刻在做什么，比如“正在为客人占卜…”。"
            offHint="只显示任务名与倒计时。"
            checked={d.progressOn}
            onChange={(v) => set('progressOn', v)}
          />
        ),
      },
      {
        id: 'settleViewOn',
        group: '数据与报告',
        searchText: '读取结算奖励详情 js xq',
        render: (d) => (
          <SettingSwitchRow
            label="读结算明细"
            onHint="每次结算读服务器的奖励明细：算进今日收益，也用来判断哪一档干累了。"
            offHint="不读明细，疲劳只按目录读数判断。"
            checked={d.settleViewOn}
            onChange={(v) => set('settleViewOn', v)}
          />
        ),
      },
      {
        id: 'attrReadOn',
        group: '数据与报告',
        searchText: '读取力量智力魅力属性 sx',
        render: (d) => (
          <SettingSwitchRow
            label="读属性与战力"
            onHint="每小时读一次力量、智力、魅力，主页显示，PK 也按真实战力挑对手。"
            offHint="不读，主页不显示属性，PK 只按名单挑。"
            checked={d.attrReadOn}
            onChange={(v) => set('attrReadOn', v)}
          />
        ),
      },
      {
        id: 'expReadOn',
        group: '数据与报告',
        searchText: '读取今日经验进度 jy',
        render: (d) => (
          <SettingSwitchRow
            label="读每日经验"
            onHint="每小时读一次今日经验和各项任务进度，主页显示。"
            offHint="不读。"
            checked={d.expReadOn}
            onChange={(v) => set('expReadOn', v)}
          />
        ),
      },
      {
        id: 'dailyReportOn',
        group: '数据与报告',
        searchText: '生成每日日报 rb',
        render: (d) => (
          <SettingSwitchRow
            label="每日报告"
            onHint="每天零点把昨天做了什么、赚了多少归档，主页能看到（保留最近 30 天）。"
            offHint="不生成报告。"
            checked={d.dailyReportOn}
            onChange={(v) => set('dailyReportOn', v)}
          />
        ),
      },
      {
        id: 'notifyWebhookEnabled',
        group: '数据与报告',
        searchText: '关页通知 webhook bark ntfy tz',
        render: (d) => (
          <SettingSwitchRow
            label="Webhook 关页通知"
            onHint="新提醒（被雇、疲劳、断火）将 POST JSON 到下方地址。"
            offHint="仅在控制台内与浏览器开启时显示提醒。"
            checked={d.notifyWebhookEnabled}
            onChange={(v) => set('notifyWebhookEnabled', v)}
          />
        ),
      },
      {
        id: 'notifyWebhookUrl',
        group: '数据与报告',
        searchText: 'Webhook 地址 url bark ntfy',
        visible: (d) => d.notifyWebhookEnabled,
        render: (d) => (
          <SettingTextRow
            label="Webhook 接收地址"
            hint="支持 Bark、ntfy 或自建转发服务，POST body 为 { text }"
            value={d.notifyWebhookUrl}
            placeholder="https://api.day.app/your-key/"
            onChange={(v) => set('notifyWebhookUrl', v)}
          />
        ),
      },
    ],
    [careerOptions, pet.pausedUntilMs],
  );

  const query = searchTerm.trim().toLowerCase();
  const groupedVisible = useMemo(() => {
    const result: { group: string; rows: SettingItemDef[] }[] = [];
    for (const group of GROUPS) {
      const rows = items.filter((item) => {
        if (item.group !== group) return false;
        if (!query && item.visible && !item.visible(draft)) return false;
        if (query) {
          const hay = `${item.group} ${item.searchText}`.toLowerCase();
          return hay.includes(query);
        }
        return true;
      });
      if (rows.length > 0) result.push({ group, rows });
    }
    return result;
  }, [items, draft, query]);

  return (
    <>
      <PetSheet
        title="托管设置"
        subtitle={saving ? '正在同步到服务端…' : '更改立即自动生效'}
        onClose={onClose}
      >
        {/* Item-Level Search Bar with Pinyin Initials & Clear Button */}
        <div className="border-b border-[var(--line-subtle)] px-5 py-2.5">
          <label className="flex h-9 items-center gap-2 rounded-[10px] bg-[var(--bg-sunken)] px-3 text-[var(--label-tertiary)]">
            <Search className="h-4 w-4 shrink-0" />
            <input
              value={searchTerm}
              onChange={(e) => setSearchTerm(e.target.value)}
              placeholder="搜单条设置（如 夜间 / yj / 召回 / zh / 火花 / hh / PK）…"
              className="w-full border-0 bg-transparent text-[14px] text-[var(--label-primary)] outline-none placeholder:text-[var(--label-tertiary)]"
            />
            {searchTerm && (
              <button
                type="button"
                onClick={() => setSearchTerm('')}
                className="grid h-5 w-5 shrink-0 place-items-center rounded-full bg-[var(--bg-surface)] text-[var(--label-secondary)] hover:text-[var(--label-primary)]"
                aria-label="清空搜索"
              >
                <X className="h-3 w-3" />
              </button>
            )}
          </label>
        </div>

        <div className="aev-scroll flex-1 overflow-y-auto px-5 pb-6">
          {saveError && (
            <div className="mt-3 rounded-[12px] bg-[var(--tint-red-soft)] px-3.5 py-2.5 text-[12px] font-medium text-[var(--tint-red-text)]">
              同步失败：{saveError}
            </div>
          )}

          {groupedVisible.length === 0 ? (
            <div className="py-12 text-center text-[13px] text-[var(--label-tertiary)]">
              没有找到与「{searchTerm}」相关的设置项
            </div>
          ) : (
            groupedVisible.map(({ group, rows }) => (
              <section
                key={group}
                ref={(el) => {
                  groupRefs.current[group] = el;
                }}
                className="pt-5 scroll-mt-3"
              >
                <div className="aev-section-label px-1 pb-2">{group}</div>
                <div
                  className={`ui-surface divide-y divide-[var(--line-subtle)] overflow-hidden transition-shadow duration-300 ${
                    highlightedGroup === group ? 'ring-2 ring-[var(--tint-blue)]' : ''
                  }`}
                >
                  {rows.map((item) => (
                    <div key={item.id}>{item.render(draft)}</div>
                  ))}
                </div>
              </section>
            ))
          )}
        </div>

        <div className="flex items-center justify-between gap-3 border-t border-[var(--line-subtle)] bg-[var(--bg-elevated)] px-5 py-3.5">
          <span className="text-[12px] text-[var(--label-secondary)]">
            {saving ? '正在保存…' : '关闭总开关时子参数会自动折叠'}
          </span>
          <Button
            variant="secondary"
            size="sm"
            loading={running}
            icon={<Power className="h-3.5 w-3.5" />}
            onClick={onRun}
          >
            立即巡检
          </Button>
        </div>
      </PetSheet>

      <ConfirmDialog
        open={riskConfirm !== null}
        title={riskConfirm?.title ?? ''}
        description={riskConfirm?.description ?? ''}
        confirmText="确认开启"
        danger
        onCancel={() => setRiskConfirm(null)}
        onConfirm={() => riskConfirm?.onConfirm()}
      />
    </>
  );
}
