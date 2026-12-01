import { useEffect, useRef, useState } from 'react';
import { Power, RefreshCw, Save } from 'lucide-react';
import { PetConfigDto, PetOverviewDto } from '../../api';
import { ConfirmDialog } from '../ui/ConfirmDialog';
import { C } from './petUtils';
import { Group, NumberRow, PetSheet, SwitchRow } from './PetPrimitives';
import { ScheduleEditor } from './ScheduleEditor';

export function SettingsSheet({
  pet,
  onClose,
  onSave,
  saving,
  onRun,
  running,
  saveError,
  onRefreshCatalog,
}: {
  pet: PetOverviewDto;
  onClose: () => void;
  onSave: (cfg: PetConfigDto) => void;
  saving: boolean;
  onRun: () => void;
  running: boolean;
  saveError?: string;
  onRefreshCatalog: () => Promise<void>;
}) {
  const [draft, setDraft] = useState<PetConfigDto>({ ...pet.config });
  const [confirmAction, setConfirmAction] = useState<'close' | 'discard' | null>(null);
  const draftRef = useRef(draft);
  draftRef.current = draft;
  const dirty = JSON.stringify(draft) !== JSON.stringify(pet.config);

  const close = () => {
    if (dirty) {
      setConfirmAction('close');
      return;
    }
    onClose();
  };

  const discard = () => {
    if (!dirty) return;
    setConfirmAction('discard');
  };

  useEffect(() => {
    const w = window as unknown as { __petDirty?: boolean };
    w.__petDirty = dirty;
    return () => {
      w.__petDirty = false;
    };
  }, [dirty]);

  useEffect(() => {
    if (!dirty) return;
    const handler = (e: BeforeUnloadEvent) => {
      e.preventDefault();
      e.returnValue = '';
    };
    window.addEventListener('beforeunload', handler);
    return () => window.removeEventListener('beforeunload', handler);
  }, [dirty]);

  const set = <K extends keyof PetConfigDto>(key: K, value: PetConfigDto[K]) => setDraft((d) => ({ ...d, [key]: value }));
  const schedule = draft.schedule ?? { enabled: false, wrap: 'loop', steps: [], rules: [] };

  return (
    <>
      <PetSheet title="设置" subtitle="所有改动保存后生效" onClose={close}>
        <div className="aev-tnum aev-scroll flex-1 overflow-y-auto px-5 pb-6">
          <Group title="托管">
            <SwitchRow label="宠物托管" hint="关掉后调度器不发任何宠物包" checked={draft.enabled} onChange={(v) => set('enabled', v)} />
            <SwitchRow label="允许付费动作" hint="服务端默认硬锁；保存后以服务端返回的最终配置为准" checked={draft.allowPaidActions} onChange={(v) => set('allowPaidActions', v)} />
          </Group>

          <Group title="后台运行">
            <SwitchRow label="夜间暂停" hint="在设定时段不发任何请求：不派新活、不照顾、不轮询，到期任务也先不结算" checked={draft.nightPauseEnabled} onChange={(v) => set('nightPauseEnabled', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">夜间暂停开始</span>
              <input
                type="time"
                className="aev-input aev-tnum !w-[104px]"
                value={`${String(Math.floor((draft.nightStartMin ?? 90) / 60)).padStart(2, '0')}:${String((draft.nightStartMin ?? 90) % 60).padStart(2, '0')}`}
                onChange={(e) => {
                  const [h, m] = e.target.value.split(':').map(Number);
                  if (Number.isFinite(h) && Number.isFinite(m)) set('nightStartMin', h * 60 + m);
                }}
              />
            </div>
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">夜间暂停结束</span>
              <input
                type="time"
                className="aev-input aev-tnum !w-[104px]"
                value={`${String(Math.floor((draft.nightEndMin ?? 390) / 60)).padStart(2, '0')}:${String((draft.nightEndMin ?? 390) % 60).padStart(2, '0')}`}
                onChange={(e) => {
                  const [h, m] = e.target.value.split(':').map(Number);
                  if (Number.isFinite(h) && Number.isFinite(m)) set('nightEndMin', h * 60 + m);
                }}
              />
            </div>
            <div className="py-2 text-[12px]" style={{ color: C.muted }}>
              开始晚于结束就是跨过零点，比如 23:00 到 02:00。
            </div>
            <NumberRow label="巡检周期" hint="秒；空闲时多久看一次" value={draft.idleRecheckSeconds} min={60} max={86400} onChange={(v) => set('idleRecheckSeconds', v)} />
            <NumberRow label="动作间隔最小" hint="毫秒" value={draft.minActionDelayMs} min={0} max={60000} onChange={(v) => set('minActionDelayMs', v)} />
            <NumberRow label="动作间隔最大" hint="毫秒" value={draft.maxActionDelayMs} min={0} max={60000} onChange={(v) => set('maxActionDelayMs', v)} />
          </Group>

          <Group title="干活">
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">干活方式</span>
              <select
                className="aev-input !w-[140px]"
                value={draft.advMode}
                onChange={(e) =>
                  setDraft((d) => ({
                    ...d,
                    advMode: e.target.value,
                    workEnabled: ['auto', 'mix', 'custom'].includes(e.target.value),
                    studyEnabled: ['auto', 'mix', 'custom'].includes(e.target.value),
                    adventureEnabled: e.target.value !== 'custom',
                  }))
                }
              >
                <option value="auto">最优调度</option>
                <option value="mix">学习优先</option>
                <option value="work">打工优先</option>
                <option value="only">只冒险</option>
                <option value="custom">排班</option>
              </select>
            </div>
            <SwitchRow label="最优调度" hint="按下面选的目标算出今天的最优安排，每做完一趟重新算" checked={draft.usePlanner} onChange={(v) => set('usePlanner', v)} />
            <SwitchRow label="打工" hint="按目标择优开岗" checked={draft.workEnabled} onChange={(v) => set('workEnabled', v)} />
            <SwitchRow label="学习" hint="按属性偏好选课" checked={draft.studyEnabled} onChange={(v) => set('studyEnabled', v)} />
            <SwitchRow label="冒险" hint="不占疲劳，按目录收益排序" checked={draft.adventureEnabled} onChange={(v) => set('adventureEnabled', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">优先什么</span>
              <select className="aev-input !w-[140px]" value={draft.goal} onChange={(e) => set('goal', e.target.value as PetConfigDto['goal'])}>
                <option value="GOLD">金币优先</option>
                <option value="POINTS">工分优先</option>
                <option value="ATTR">属性优先</option>
              </select>
            </div>
            <SwitchRow label="均衡学习" hint="力量/智力/魅力三属性轮转" checked={draft.balancedStudy} onChange={(v) => set('balancedStudy', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">练什么</span>
              <select className="aev-input !w-[140px]" value={draft.studyAttr} onChange={(e) => set('studyAttr', e.target.value)}>
                <option value="">任意</option>
                <option value="力量">力量</option>
                <option value="智力">智力</option>
                <option value="魅力">魅力</option>
                <option value="随机">随机</option>
              </select>
            </div>
            <NumberRow label="每天最多打工" hint="-1 = 不限" value={draft.maxWorkPerDay} min={-1} max={999} onChange={(v) => set('maxWorkPerDay', v)} />
            <NumberRow label="每天最多学习" hint="-1 = 不限" value={draft.maxStudyPerDay} min={-1} max={999} onChange={(v) => set('maxStudyPerDay', v)} />
            <NumberRow label="每天最多冒险" hint="-1 = 不限" value={draft.maxAdventurePerDay} min={-1} max={999} onChange={(v) => set('maxAdventurePerDay', v)} />
            <NumberRow label="探测职业数" hint="自动选岗时最多读几个职业目录" value={draft.careerProbeLimit} min={1} max={12} onChange={(v) => set('careerProbeLimit', v)} />
            <NumberRow label="固定职业 type" hint="0 = 自动" value={draft.preferCareerType} min={0} max={9999} onChange={(v) => set('preferCareerType', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">
                刷哪个
                <span className="mt-0.5 block text-[12px]" style={{ color: C.muted }}>
                  只冒险时固定刷哪个冒险，留空=自动
                </span>
              </span>
              <input className="aev-input !w-[160px]" placeholder="自动" value={draft.preferAdventureName} onChange={(e) => set('preferAdventureName', e.target.value)} />
            </div>
            <NumberRow label="冒险金币估算" hint="目录不回本金时的兜底期望，0=不用" value={draft.adventureEvGoldHint} min={0} max={10000} onChange={(v) => set('adventureEvGoldHint', v)} />
            <SwitchRow label="打工自动用加成道具" hint="每趟打工开始后自动用一瓶；背包里没有就跳过" checked={draft.workItemEnabled} onChange={(v) => set('workItemEnabled', v)} />
            <SwitchRow label="学习自动用加成道具" hint="每趟学习开始后自动用一瓶；每趟限 1 杯" checked={draft.studyItemEnabled} onChange={(v) => set('studyItemEnabled', v)} />
            <NumberRow
              label="学习/打工鼓励次数"
              hint="0=不鼓励；1=开局一次；其余每 20 秒在任务中补发"
              value={draft.encourageTimes}
              min={0}
              max={10}
              onChange={(v) => setDraft((d) => ({ ...d, encourageTimes: v, encourageEnabled: v > 0 }))}
            />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">
                学习停课线
                <span className="mt-0.5 block text-[12px]" style={{ color: C.muted }}>
                  属性优先时，打折太狠的课不排
                </span>
              </span>
              <select className="aev-input !w-[170px]" value={draft.studyBrake} onChange={(e) => set('studyBrake', e.target.value)}>
                <option value="none">不设线</option>
                <option value="full">只在全额时段上课</option>
                <option value="no10">一折时段停课</option>
              </select>
            </div>
            <SwitchRow label="页面规则合规链" hint="开任务前 0x96a4 门禁 + 0x96a6 上报" checked={draft.pageRulesGate} onChange={(v) => set('pageRulesGate', v)} />
            <SwitchRow label="天色不对自动召回" hint="自动或排班派出的冒险刚出发就发现天色不对时，立刻召回重新出发" checked={draft.weatherGuard} onChange={(v) => set('weatherGuard', v)} />
            <NumberRow label="任务间隔" hint="秒；一件任务做完后隔这么久再开始下一件" value={draft.shortAdvGapSeconds} min={0} max={3600} onChange={(v) => set('shortAdvGapSeconds', v)} />
            <NumberRow label="全局任务间隔" hint="秒；每件任务结算/召回后歇这么久" value={draft.taskGapSeconds} min={0} max={3600} onChange={(v) => set('taskGapSeconds', v)} />
            <NumberRow label="结算等待" hint="秒；任务时间到了之后，等几秒再去结算" value={draft.settleGraceSeconds} min={0} max={300} onChange={(v) => set('settleGraceSeconds', v)} />
            <NumberRow label="学工疲劳线" hint="分钟；到线提醒并影响规则" value={draft.payTiredMinutes} min={60} max={1440} onChange={(v) => set('payTiredMinutes', v)} />
          </Group>

          <Group title="金币与雇佣">
            <NumberRow label="金币底线" hint="金币；交学费后至少还剩这么多" value={draft.reserveGold} min={0} max={100000} onChange={(v) => set('reserveGold', v)} />
            <NumberRow label="今日可亏金币" hint="金币；超过当天不再花钱" value={draft.dailySpendCapGold} min={1} max={1000000} onChange={(v) => set('dailySpendCapGold', v)} />
            <NumberRow label="属性优先可亏金币" hint="0=不亏；超过金币底线不穿" value={draft.attrLossBudget} min={0} max={100000} onChange={(v) => set('attrLossBudget', v)} />
            <SwitchRow label="开工雇佣好友" hint="开工时雇佣一个好友，优先挑加成最高的" checked={draft.autoHireFriend} onChange={(v) => set('autoHireFriend', v)} />
            <NumberRow label="每天最多雇几次" hint="-1 = 不限" value={draft.hireMaxPerDay} min={-1} max={999} onChange={(v) => set('hireMaxPerDay', v)} />
            <NumberRow label="雇佣探测人数" hint="最多探几个好友" value={draft.hireProbeLimit} min={1} max={20} onChange={(v) => set('hireProbeLimit', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">雇佣名单模式</span>
              <select className="aev-input !w-[140px]" value={draft.hireListMode} onChange={(e) => set('hireListMode', e.target.value)}>
                <option value="wl">白名单</option>
                <option value="bl">黑名单</option>
              </select>
            </div>
            <div className="border-b py-3" style={{ borderColor: C.line }}>
              <div className="text-[15px]">雇佣名单</div>
              <div className="mt-0.5 text-[12px]" style={{ color: C.muted }}>
                每行一个 QQ 号；白名单只雇名单内，黑名单排除名单内
              </div>
              <textarea
                className="aev-input mt-2 min-h-[64px] w-full resize-y"
                value={(draft.hireList ?? []).join('\n')}
                onChange={(e) => set('hireList', e.target.value.split(/[\s,，]+/).map((x) => x.trim()).filter(Boolean))}
              />
            </div>
          </Group>

          <Group title="被好友雇走">
            <SwitchRow label="被雇走时自动召回" hint="确认被好友雇走后，进度到 71% 自动叫回来" checked={draft.recallEnabled} onChange={(v) => set('recallEnabled', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">什么时候召回</span>
              <select className="aev-input !w-[170px]" value={draft.recallMode} onChange={(e) => set('recallMode', e.target.value)}>
                <option value="best_split">拿到大头再召回</option>
                <option value="immediate">立刻召回</option>
              </select>
            </div>
            <SwitchRow label="增强识别" hint="认不出是不是被雇走时也直接按上面的时机召回，包括你亲手开的工" checked={draft.recallExternalOn} onChange={(v) => set('recallExternalOn', v)} />
            <NumberRow label="召回进度" hint="%；默认 71，0 = 关闭" value={Math.round(draft.recallAtProgress * 100)} min={0} max={100} onChange={(v) => set('recallAtProgress', v / 100)} />
            <SwitchRow label="到期发领奖" hint="到点像在 QQ 页面里一样点一下领奖" checked={draft.settleClaimOn} onChange={(v) => set('settleClaimOn', v)} />
            <NumberRow label="出窗收尾提前量" hint="分钟；原版默认 10" value={draft.windowWrapUpMinutes} min={0} max={120} onChange={(v) => set('windowWrapUpMinutes', v)} />
            <SwitchRow label="检查是否被雇佣" hint="每 10 分钟看一眼 QQ 宠物的消息，找“雇佣了你”的通知" checked={draft.hiredPollEnabled} onChange={(v) => set('hiredPollEnabled', v)} />
            <SwitchRow label="被雇佣时提醒" hint="确认被好友雇走、进度到 71% 时提醒；自动召回开着时不提醒" checked={draft.hireAlertOn} onChange={(v) => set('hireAlertOn', v)} />
          </Group>

          <Group title="照顾与补给">
            <SwitchRow label="自动照顾" hint="体力/清洁低于阈值先喂/洗" checked={draft.careEnabled} onChange={(v) => set('careEnabled', v)} />
            <SwitchRow label="饱食不足马上喂" hint="照顾检查时只要饱食没满就喂到满，不等低于体力阈值" checked={draft.feedFull} onChange={(v) => set('feedFull', v)} />
            <NumberRow label="体力低于多少就喂" hint="体力低于它先喂饱再干活" value={draft.feedThreshold} min={0} max={100} onChange={(v) => set('feedThreshold', v)} />
            <NumberRow label="清洁低于多少就洗" hint="清洁低于它先洗干净再干活" value={draft.cleanThreshold} min={0} max={100} onChange={(v) => set('cleanThreshold', v)} />
            <NumberRow label="照顾目标" hint="喂/洗到多少" value={draft.careTarget} min={1} max={100} onChange={(v) => set('careTarget', v)} />
            <NumberRow label="单轮最多照顾" hint="次" value={draft.maxCareActionsPerCycle} min={1} max={20} onChange={(v) => set('maxCareActionsPerCycle', v)} />
            <SwitchRow label="用完自动补货（饼干）" hint="饼干用完，用金币买" checked={draft.autoBuyFood} onChange={(v) => set('autoBuyFood', v)} />
            <SwitchRow label="用完自动补货（香皂）" hint="香皂用完，用金币买" checked={draft.autoBuyBath} onChange={(v) => set('autoBuyBath', v)} />
            <NumberRow label="饼干补货量" value={draft.foodRestock} min={1} max={99} onChange={(v) => set('foodRestock', v)} />
            <NumberRow label="香皂补货量" value={draft.bathRestock} min={1} max={99} onChange={(v) => set('bathRestock', v)} />
            <NumberRow label="饼干单价" hint="金币" value={draft.biscuitPrice} min={0} max={10000} onChange={(v) => set('biscuitPrice', v)} />
            <NumberRow label="香皂片单价" hint="金币" value={draft.soapPrice} min={0} max={10000} onChange={(v) => set('soapPrice', v)} />
          </Group>

          <Group title="每日白捡">
            <SwitchRow label="每日签到领食物" hint="每天领一次签到送的饼干" checked={draft.checkinEnabled} onChange={(v) => set('checkinEnabled', v)} />
            <SwitchRow label="信箱一键领取" hint="每 6 小时一键领一次信箱奖励" checked={draft.mailEnabled} onChange={(v) => set('mailEnabled', v)} />
            <SwitchRow label="自动领福袋" hint="自己名下、好友头像上，有福袋就自动领" checked={draft.coinBagEnabled} onChange={(v) => set('coinBagEnabled', v)} />
            <NumberRow label="每日领福袋上限" hint="-1 = 不限" value={draft.coinBagMaxPerDay} min={-1} max={999} onChange={(v) => set('coinBagMaxPerDay', v)} />
            <NumberRow label="福袋扫描间隔" hint="分钟；到点扫一次，不等手头任务结束" value={draft.coinBagEveryMin} min={1} max={60} onChange={(v) => set('coinBagEveryMin', v)} />
            <SwitchRow label="每日领 SVIP 礼包" hint="每天自动领取 SVIP 每日礼包" checked={draft.vipGiftEnabled} onChange={(v) => set('vipGiftEnabled', v)} />
            <SwitchRow label="每日领学习道具" hint="每天领一次免费学习道具" checked={draft.dailyItemEnabled} onChange={(v) => set('dailyItemEnabled', v)} />
            <SwitchRow label="日记点赞" hint="每天给最近几篇日记点赞" checked={draft.diaryLikeEnabled} onChange={(v) => set('diaryLikeEnabled', v)} />
            <NumberRow label="日记点赞天数" value={draft.diaryLikeTailDays} min={1} max={7} onChange={(v) => set('diaryLikeTailDays', v)} />
          </Group>

          <Group title="火花">
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">火花名单模式</span>
              <select className="aev-input !w-[140px]" value={draft.sparkListMode} onChange={(e) => set('sparkListMode', e.target.value)}>
                <option value="bl">黑名单</option>
                <option value="wl">白名单</option>
              </select>
            </div>
            <SwitchRow label="每天自动踩好友" hint="每天踩所有 QQ 宠物好友各一次，火花名单里排除的人除外" checked={draft.sparkEnabled} onChange={(v) => set('sparkEnabled', v)} />
            <SwitchRow label="回踩访客" hint="非好友访客踩了你，就自动回踩一次，每人每天一次" checked={draft.sparkReturnEnabled} onChange={(v) => set('sparkReturnEnabled', v)} />
            <SwitchRow label="火花快清零提醒" hint="待重燃且断 5 天时提醒" checked={draft.sparkRemindOn} onChange={(v) => set('sparkRemindOn', v)} />
            <SwitchRow label="今晚熄灭提醒" hint="到时间提醒今天还没互踩完的好友" checked={draft.sparkTonightOn} onChange={(v) => set('sparkTonightOn', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">今晚熄灭提醒</span>
              <input
                type="time"
                className="aev-input aev-tnum !w-[104px]"
                value={`${String(Math.floor((draft.sparkTonightAtMin ?? 1260) / 60)).padStart(2, '0')}:${String((draft.sparkTonightAtMin ?? 1260) % 60).padStart(2, '0')}`}
                onChange={(e) => {
                  const [h, m] = e.target.value.split(':').map(Number);
                  if (Number.isFinite(h) && Number.isFinite(m)) set('sparkTonightAtMin', h * 60 + m);
                }}
              />
            </div>
            <NumberRow label="每轮火花人数" value={draft.sparkPerRound} min={1} max={50} onChange={(v) => set('sparkPerRound', v)} />
            <NumberRow label="火花每日上限" hint="-1 = 不限" value={draft.sparkMaxPerDay} min={-1} max={999} onChange={(v) => set('sparkMaxPerDay', v)} />
            <div className="py-2 text-[12px]" style={{ color: C.muted }}>
              火花名单在「火花」页管理；黑名单排除、白名单只踩名单内。
            </div>
          </Group>

          <Group title="PK">
            <SwitchRow label="任务中顺带 PK" hint="主任务进行时顺手挑比自己弱的好友 PK" checked={draft.pkEnabled} onChange={(v) => set('pkEnabled', v)} />
            <SwitchRow label="PK 输了拉黑对方" hint="PK 输了就把对方移出互动范围，之后不再和他 PK" checked={draft.pkBlacklistOnLoss} onChange={(v) => set('pkBlacklistOnLoss', v)} />
            <NumberRow label="每天最多 PK" hint="-1 = 不限" value={draft.pkMaxPerDay} min={-1} max={999} onChange={(v) => set('pkMaxPerDay', v)} />
            <NumberRow label="只挑多弱的对手" hint="%；对手战力不超过我的这个比例" value={draft.pkMarginPct} min={50} max={100} onChange={(v) => set('pkMarginPct', v)} />
            <NumberRow label="PK 触发概率" hint="%；每次空闲时挑战的概率" value={draft.pkChancePercent} min={1} max={100} onChange={(v) => set('pkChancePercent', v)} />
          </Group>

          <Group title="帮好友照顾">
            <SwitchRow label="替好友喂食洗澡" hint="好友饿了脏了，用你自己的饼干和香皂帮一把" checked={draft.friendCareEnabled} onChange={(v) => set('friendCareEnabled', v)} />
            <NumberRow label="好友低于多少才帮" hint="体力或清洁低于它才出手" value={draft.friendCareFloor} min={0} max={100} onChange={(v) => set('friendCareFloor', v)} />
            <NumberRow label="每天最多帮几次" hint="喂食和洗澡合计；-1 = 不限" value={draft.friendCareMaxPerDay} min={-1} max={999} onChange={(v) => set('friendCareMaxPerDay', v)} />
            <SwitchRow label="喂完告诉对方" hint="替好友喂完，给对方发一条“我喂了你的宠物”" checked={draft.feedPushEnabled} onChange={(v) => set('feedPushEnabled', v)} />
            <SwitchRow label="好友一键照顾" hint="对需要照顾的好友用 QQ 的一键照顾，道具不够时服务器会直接扣金币" checked={draft.friendOneClickEnabled} onChange={(v) => set('friendOneClickEnabled', v)} />
            <NumberRow label="每天最多一键照顾" hint="次；-1 = 不限" value={draft.friendOneClickMaxPerDay} min={-1} max={999} onChange={(v) => set('friendOneClickMaxPerDay', v)} />
          </Group>

          <Group title="好友名单">
            <SwitchRow label="好友互动" hint="访问、踩踩、摸摸；关掉后只做自己的" checked={draft.friendEnabled} onChange={(v) => set('friendEnabled', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">互动名单模式</span>
              <select className="aev-input !w-[140px]" value={draft.friendListMode} onChange={(e) => set('friendListMode', e.target.value)}>
                <option value="bl">黑名单</option>
                <option value="wl">白名单</option>
              </select>
            </div>
            <div className="border-b py-3" style={{ borderColor: C.line }}>
              <div className="text-[15px]">互动名单</div>
              <div className="mt-0.5 text-[12px]" style={{ color: C.muted }}>
                每行一个 QQ 号；黑名单排除、白名单只互动名单内
              </div>
              <textarea
                className="aev-input mt-2 min-h-[72px] w-full resize-y"
                value={(draft.friendList ?? []).join('\n')}
                onChange={(e) => set('friendList', e.target.value.split(/[\s,，]+/).map((x) => x.trim()).filter(Boolean))}
              />
            </div>
            <NumberRow label="互动间隔" hint="分钟；0 = 每个窗口一次" value={draft.friendIntervalMinutes} min={0} max={1440} onChange={(v) => set('friendIntervalMinutes', v)} />
            <NumberRow label="每轮好友数" value={draft.friendMaxPerCycle} min={1} max={100} onChange={(v) => set('friendMaxPerCycle', v)} />
            <SwitchRow label="访问好友家" checked={draft.friendVisit} onChange={(v) => set('friendVisit', v)} />
            <SwitchRow label="踩踩" checked={draft.friendPoke} onChange={(v) => set('friendPoke', v)} />
            <SwitchRow label="自动摸好友" hint="每天把好友的宠物各摸一次，好友心情 +2" checked={draft.friendPat} onChange={(v) => set('friendPat', v)} />
            <SwitchRow label="只摸有火花的好友" hint="普通好友不摸" checked={draft.patSparkOnly} onChange={(v) => set('patSparkOnly', v)} />
            <SwitchRow label="回踩今日访客" hint="今天来踩过我的非好友也回踩" checked={draft.likeBackEnabled} onChange={(v) => set('likeBackEnabled', v)} />
            <NumberRow label="好友池刷新" hint="分钟；0=不自动刷新，仍可手动刷新" value={draft.friendRosterRefreshMinutes} min={0} max={1440} onChange={(v) => set('friendRosterRefreshMinutes', v)} />
          </Group>

          <Group title="数据与报告">
            <SwitchRow label="读任务叙事" hint="任务进行中读一次进度，主页显示在做什么" checked={draft.progressOn} onChange={(v) => set('progressOn', v)} />
            <SwitchRow label="读结算明细" hint="任务到期后读奖励明细，计入今日收益并用于判疲劳" checked={draft.settleViewOn} onChange={(v) => set('settleViewOn', v)} />
            <SwitchRow label="用实收校准收益" hint="目录不报金币时，按职业和时长用真实实收参与择优" checked={draft.learnRewardsOn} onChange={(v) => set('learnRewardsOn', v)} />
            <SwitchRow label="读属性与战力" hint="每小时读一次力量/智力/魅力" checked={draft.attrReadOn} onChange={(v) => set('attrReadOn', v)} />
            <SwitchRow label="读每日经验" hint="每小时读一次今日经验和子任务进度" checked={draft.expReadOn} onChange={(v) => set('expReadOn', v)} />
            <SwitchRow label="每日报告" hint="每天零点归档昨日报告" checked={draft.dailyReportOn} onChange={(v) => set('dailyReportOn', v)} />
          </Group>

          <Group title="外观">
            <div className="py-3 text-[12px] leading-6" style={{ color: C.muted }}>
              主题跟随 AutoSinIn 控制台；减少动效按系统设置。
            </div>
          </Group>

          <Group title="诊断与反馈">
            <SwitchRow label="关页 Webhook 通知" hint="把新提醒 POST 到 Bark/ntfy/自建地址" checked={draft.notifyWebhookEnabled} onChange={(v) => set('notifyWebhookEnabled', v)} />
            <div className="flex items-center justify-between gap-3 border-b py-3" style={{ borderColor: C.line }}>
              <span className="text-[15px]">Webhook URL</span>
              <input className="aev-input !w-[240px]" placeholder="https://..." value={draft.notifyWebhookUrl ?? ''} onChange={(e) => set('notifyWebhookUrl', e.target.value)} />
            </div>
            <div className="py-3 text-[12px] leading-relaxed" style={{ color: C.muted }}>
              <div>最近动作：{pet.lastAction || '—'}</div>
              <div>最近结算：{pet.lastOutcome || '—'}</div>
              <div>最近错误：{pet.lastError || '—'}</div>
              <div>
                调度：{pet.scheduler.running ? '运行中' : '已停'} · 并行 {pet.scheduler.accountsInFlight}
              </div>
              <div>最近一轮：{pet.scheduler.lastCycleDetail || 'idle'}</div>
            </div>
          </Group>

          <Group title="关于">
            <div className="py-3 text-[12px] leading-6" style={{ color: C.muted }}>
              Autoqqpet · AutoSinIn Web 控制台 · 与腾讯无关
            </div>
          </Group>

          <ScheduleEditor schedule={schedule} catalog={pet.catalog} onRefreshCatalog={onRefreshCatalog} onChange={(next) => set('schedule', next)} />
        </div>

        {saveError && (
          <div className="mx-5 mb-1 rounded-xl px-3 py-2 text-[12px]" style={{ background: `color-mix(in srgb, ${C.danger} 10%, transparent)`, color: C.danger }}>
            保存失败：{saveError}
          </div>
        )}
        <div className="flex gap-2 border-t px-5 py-4" style={{ borderColor: C.line, background: 'var(--aev-raised)' }}>
          <button type="button" className="aev-btn aev-btn-secondary" onClick={onRun} disabled={running}>
            {running ? <RefreshCw className="h-4 w-4 animate-spin" /> : <Power className="h-4 w-4" />}
            立即巡检
          </button>
          {dirty && (
            <button type="button" className="aev-btn aev-btn-secondary" onClick={discard} disabled={saving}>
              放弃修改
            </button>
          )}
          <button
            type="button"
            className="aev-btn aev-btn-primary flex-1"
            onClick={() => {
              (document.activeElement as HTMLElement | null)?.blur();
              window.setTimeout(() => onSave(draftRef.current), 0);
            }}
            disabled={!dirty || saving}
          >
            {saving ? <RefreshCw className="h-4 w-4 animate-spin" /> : <Save className="h-4 w-4" />}
            保存策略
          </button>
        </div>
      </PetSheet>

      <ConfirmDialog
        open={confirmAction !== null}
        title={confirmAction === 'close' ? '放弃未保存的策略修改？' : '放弃所有未保存的修改？'}
        description="当前有未保存的宠物托管策略，放弃后将恢复为上次保存的配置。"
        confirmText="放弃修改"
        danger
        onCancel={() => setConfirmAction(null)}
        onConfirm={() => {
          const action = confirmAction;
          setConfirmAction(null);
          if (action === 'close') onClose();
          else setDraft({ ...pet.config });
        }}
      />
    </>
  );
}
