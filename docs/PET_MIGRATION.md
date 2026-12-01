# Autoqqpet → autosinin-server 迁移说明

本文记录把 [Autoqqpet](https://github.com/Juwan-Hwang/Autoqqpet)（Android Xposed + Compose 单机客户端）
的 QQ 宠物业务引擎迁移为 **autosinin-server 多账号无头协议服务** 的落点、语义与边界。

## 1. 架构映射

| 维度 | Autoqqpet（Android） | autosinin-server（本仓库） |
| --- | --- | --- |
| 运行载体 | QQ 进程内 Xposed Hook + 前台 Service | 容器内独立 JVM（Ktor + `SsoClient` 长连接池） |
| 账号模型 | 单机当前登录 QQ | 按 `uin` 隔离：会话、账本、策略、随机在线窗口 |
| 发包通道 | `QQPetBridge` 反射宿主 `PetPbDelegate` / `WebSsoDirect` | `PetGateway` → `ProtoTransport.sendOidb` / `sendPbRaw`（`AcidifyTransport`） |
| 持久化 | `SharedPreferences` / `PrefsXml` / `DailyStore` | `PetLedgerStore` → `AccountLedger.kv_state` + `task_runs` |
| 驱动 | `AlarmScheduler` + `TickDriver` + AutoRunner 巨石循环 | `PetSchedulerService`（每 30s tick）+ `PetCycleRunner`（单轮四步） |
| 配置/监控 | Compose 页面 | Ktor REST + Web 控制台「QQ 宠物」标签页 |

## 2. 目录落点

```
server/src/main/kotlin/io/github/luna/autosinin/
├── protocol/pet/                    # 纯协议层（零 Android / 零服务端状态）
│   ├── PetCommands.kt               # 命令号/场景号/错误码单一真源（原 net/Commands.kt）
│   ├── PetProto.kt                  # wire 编解码 + petPb 构造器（原 net/ProtoBuf.kt）
│   ├── PetModels.kt                 # 数据模型（原 pet/Models.kt + Attr）
│   ├── PetOuting.kt                 # 出门记录/详情模型（原 pet/Outing.kt）
│   ├── PetParsers.kt                # 回包解析（原 pet/parse/Parsers.kt）
│   ├── PetRichText.kt               # 叙事富文本清洗（原 pet/parse/RichText.kt）
│   ├── PetFatigueText.kt / PetCaps.kt
│   ├── PetResult.kt                 # Ok/Rejected/Transport/Unverified/Skipped
│   ├── PetGateway.kt                # 传输网关（OIDB 信封拆解 + 读重试 + 写 one-shot）
│   ├── PetSessionApi.kt             # 按 uin 的 petId/子命令试通会话
│   └── api/                         # 各命令族（原 pet/service/*）
│       ├── PetProfileApi.kt         # 0x96f2 / 0x9ad4 / 0x9b62 / 0x9abe
│       ├── PetCareApi.kt            # 0x9949 / 0x9bf1 / 0x9bf2 / 0x992d / 0x9bf3 / 0x9bd0 / 0x9c6d
│       ├── PetStoryApi.kt           # 0x975a/f/9874/9b60/9ab2/975e/9760/9c44/96a4/96a6
│       ├── PetFriendApi.kt          # 0x985d/985b/9875/9b80/9d70/9d71/9bb3/9b87/985e/994a
│       ├── PetMailApi.kt            # 0x9c11 / 0x9c19
│       ├── PetItemApi.kt            # 0x9bd5 / 0x9d9e / 0x9e9c
│       ├── PetDiaryApi.kt           # 0x9762 / 0x9ba3
│       ├── PetVipApi.kt             # 0x9bd4 + WebSSO 0x9377
│       ├── PetAdRewardApi.kt        # 能力声明（服务端不伪造广告曝光）
│       └── PetApis.kt               # 门面（原 QQPetService）
└── server/pet/                      # 多账号状态机、策略、调度
    ├── PetAccountState.kt           # 配置 + 当日状态（原 DailyStore/Store 的协议子集）
    ├── PetLedgerStore.kt            # kv_state 持久化 + 任务流水
    ├── PetSceneEconomics.kt         # 目录文本 → 课程/岗位/冒险经济数据
    ├── PetOptimalPlanner.kt         # 数学最优调度（原 optimizer/OptimalPlanner.kt）
    ├── PetPlanner.kt                # 目录读数 → 开什么任务（求解器 + 贪心回退）
    ├── PetGuards.kt                 # Ban 冷却/连拒/预算/召回（CareBan+PayMonitor+RecallGuard）
    ├── PetGoldBaseline.kt           # 手动消费基线校正
    ├── PetHireDetect.kt             # 0x994a 被雇通知匹配/时间窗绑定
    ├── PetSchedule.kt               # 自定义排班模型 + 顺序/次数/分钟推进 + 例外规则
    ├── PetPauseGate.kt              # 夜间暂停闸
    ├── PetPayMonitor.kt             # 疲劳线/结算实收降幅
    ├── PetCycleRunner.kt            # 单轮：读快照 → 决策 → 单步 → 写账本
    ├── PetSchedulerService.kt       # 在线窗口内的独立节拍器
    ├── PetService.kt                # 控制面：overview / 手动巡检 / 配置读写
    └── PetRuntime.kt                # 按 uin 缓存 PetApis 会话
```

## 3. 关键改造

### 3.1 发包壳

原 `QQPetBridge` 拿到的是**已剥 OIDB 信封的业务 body**，`code` 直接是业务错误码。
服务端 `ProtoTransport.sendOidb` 发的是 `{1:cmd,2:serviceType,4:body,6:platform}` 信封，回包同样是信封：

- `PetGateway` 统一拆 `3=retcode`、`4=body`；
- retcode 非 0 → `PetServerError(code)`，因此 `135075 petId 失效` 会触发
  “刷新 petId → 用新 petId 现拼 body 重试一次”（`PetIdRefresh`）；
- 读命令空回包按原项目口径重试 3 次（350ms 间隔），写命令严格 one-shot。

### 3.2 状态

所有状态按 `uin` 落到 SQLite `kv_state`：

| 键 | 内容 |
| --- | --- |
| `pet.config.<uin>` | `PetPolicyConfig` JSON（策略开关/阈值/上限） |
| `pet.state.<uin>` | `PetAccountState` JSON（身份、四维、当日计数、奖励、pending story、冷却、nextWakeAtMs） |

跨天由 `PetAccountState.day` 滚动：清零计数/奖励/冷却/疲劳，保留 petId 与进行中的 story。
控制台任务账本额外写入 `pet_cycle`（每轮）与 `qq_pet_daily`（当天汇总）两个 key，不进入
`TaskEngine.DEFAULT_TASKS`，因此不会改变现有 15 个日常任务的执行。

### 3.3 调度

`PetSchedulerService` 与 `TaskScheduler` 是**双轨**：

- 窗外（`OFFLINE_WINDOW`）绝对不发包；
- 窗内且 `sessionManager.isOnline(uin)` 时，按 `nextWakeAtMs` 到点跑一轮；
- 出窗前 `windowWrapUpMinutes` 分钟做一次收尾（照顾/召回），每天一次；
- 每账号串行，不同账号可并发。

`PetCycleRunner` 单轮流程：

1. `0x99f2` 读本人资料（同时刷新 petId）；
2. `0x96f2` 读四维 + 金币，并做手动消费基线校正；
3. 每日领取：签到食物、信箱一键、每日免费道具、金币袋、VIP（可选）；
4. 照顾：体力/清洁低于阈值 → 补货（受预算/预留金约束）→ 喂/洗 → 数值复查；
5. 故事：进行中→天气守卫/召回/到期结算；空闲→读目录→`PetPlanner` 决策→页面规则门禁→开课/开工/冒险；
6. 好友互动：按间隔节流，访问/踩踩/摸摸/回踩/福袋；
7. 写状态 + 任务流水 + 下次唤醒。

## 4. REST API

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/accounts/{uin}/pet` | 宠物面板、当日计数/奖励、pending、策略、调度状态 |
| POST | `/api/accounts/{uin}/pet/run` | 手动触发一轮（离线时尝试临时建连，跑完断开） |
| GET | `/api/accounts/{uin}/pet/config` | 读取策略 |
| PUT | `/api/accounts/{uin}/pet/config` | 部分更新策略（JSON 合并到现有配置） |
| GET | `/api/pet/scheduler` | 宠物调度器状态 |

Web 控制台在账号详情页新增「QQ 宠物」标签页。界面按 Autoqqpet 的 Aevum 设计语言
（纸与墨、`docs/design/DESIGN.md`）**1:1 搬到 Web**，不是重新设计：

- 顶部 `AUTOQQPET` + 宠物名 + 设置入口；
- 舞台：团子（呼吸/眨眼/睡觉）、进度环、状态标题、叙事、倒计时、连接/调度行；
- 提醒条（托管暂停 / 疑似被雇佣 / 最近错误 / 长连接离线）；
- 大号托管开关；
- 「怎么干活」（最优调度 / 只冒险 / 排班）、「优先什么」（金币/工分/属性）、「练什么」、「刷哪个」；
- 宠物数值（体力/清洁/心情/金币/综合）、属性与经验；
- 今日收益、今天（次数 + 时长构成条）、时间线；
- 设置抽屉：干活/照顾/社交/领取/安全/节奏/诊断分组。

> 原界面是 Jetpack Compose（Android），无法在浏览器里直接运行；这里移植的是它的设计令牌、
> 页面结构、文案与交互状态。排班屏（`ScheduleScreen`）尚未迁移，因此主页的「排班」挡位置灰、
> 并给出说明。深链：`/?tab=pet`（调试用 `&petSettings=1` 可直接展开设置）。

### 3.4 P0 正确性修复（本次）

- `0x975a` 缺 storyId 时用 pending 补，不再把进行中的任务当“已结束”结算。
- 新增 `startedStoryIds` 台账 + `startClaim`（10 分钟）：开工回包丢失/为空时，下一轮从状态或 0x9876 领回自家任务；不会叠发第二发。
- 召回默认只认 0x994a 确认的被雇打工；`recallExternalOn` 才允许外部打工直接召回；自家任务不主动召回。
- 福袋区分自己/好友：事件流里的好友袋用好友 petId 领，自己的用自己 petId。
- 学费计入模块支出；金币基线只拿“上次观测以来”的支出做校正，观测后清零。
- 次数/时长按 storyId 去重（`countTaskOnce`），开局/认领/结算多路径不会重复计数。

### 3.5 PK / 排班 / 诊断日报（本次）

- **PK**：空闲时按 `pkChancePercent` 概率打一场；只挑好友池里战力 ≤ 我方 `pkMarginPct` 的对手；
  开始 6900 → 等 8~10 秒 → 召回（被拒再结算）→ **只读结算称号 18.8 判输赢**，不拿金币差猜。
  输赢/奖励写计数器与时间线；结算未确认会落成 pending 下一轮补收。
- **自定义排班**：`PetSchedule`（step: study/work/adventure × count/minutes/forever，wrap: loop/stop）。
  服务端按顺序执行、跳过禁用步骤、按 storyId 计进度；主页「怎么干活」的「排班」不再置灰。
  未迁移原版例外规则（金币低转打工、学费不足暂停、按组+时长钉条目）。
- **日报/诊断**：跨天时把旧状态压成 `PetDayReport` 存为 `yesterdayReport`；`GET /pet` 同时返回
  `report` 与 `yesterday`。控制台「诊断」抽屉展示今日/昨日日报、调度状态、计数、时间线与宠物流水。
- 新增计数器：`pk`/`pk_win`/`pk_loss`/`recall`/`error`。

### 3.6 规则 / 拉黑 / 历史 / 提醒 / 火花（本轮）

- **排班例外规则**：`gold_below`、`stamina_below`、`clean_below`、`study_fee_unaffordable`、
  `step_unavailable`、`pay_tired`；处理方式 `pause/work/study/adventure/care/skip_step`。
  规则只在当前步做不了时匹配；没写规则默认跳过。步骤新增 `career`/`attr`/`dur`，按“组+时长”钉条目。
- **PK**：新增 `pkHistory`（最近 50 场）、`pkExcludedUins`、`pkBlacklistOnLoss`。
  输了可把对手移出 PK/互动/火花范围；日报有 `pkWinRate`；诊断页可单人或全部解除。
- **多日日报**：`reportHistory` 保留最近 30 天；诊断页「最近 7 天」按金币差额画条。
- **PauseGate**：夜间暂停（`nightPauseEnabled`/`nightStartMin`/`nightEndMin`），命中期间不发包，
  唤醒时间排到时段结束；服务端没有息屏状态，未迁移息屏暂停。
- **PayMonitor**：`PetPayMonitor` 保留结算实收降幅判定与 8 小时疲劳线；疲劳到线挂 `pay_tired` 提醒。
- **Alerts**：`PetAlert` 列表 + `dismissedAlerts`；首页/诊断展示，可划掉，同一事件不再重复。
- **火花**：`sparkRoster` 缓存完整 0x9b87 名册；`spark` 断火提醒（gapDays≥5）、
  `spark_tonight` 20:00 后未互踩提醒；Spark 页可单人补踩。
- **UI**：新增排班页、火花页、关于页；诊断页增加提醒/PK/最近 7 天；设置页增加排班规则、
  PK 拉黑、夜间暂停、疲劳线。

### 3.7 收益学习 / 系统通知（本轮）

- **收益学习**：`rewardSamples` 记实收（次数、金币、工分、属性），按原版口径分键：
  - 自做打工：`w2<sub>` + `w2c<职业>t<时长>`（职业/时长优先，sub 兜底，兼容旧 `w<时长>`）
  - 雇佣打工：`h<sub>` + `hc<职业>t<时长>`
  - 冒险：`a<时长>`（冒险 sub 真机为 0，只能按时长）
  - 学习：`s<sub>`
  样本 ≥2 才取均值（目录补价至少 1 个样本即可用，优先职业+时长键）；目录没回本金
  （`incomeKnown=false` 或 0）时用均值补岗位/冒险定价，`JobInfo.incomeLearned=true` 标记。
  诊断页有「收益学习」表。最多保留 128 个 key。
  - **满档还原**：自做打工按 `tierFactor` 把实收折回 0-8h/8-12h/12h+ 三档的满档价再入账；
    雇佣工按原值。
  - **冒险到顶**：`adv_gold`/`adv_nogold_streak` 判定；有正收益后连续 30 趟 0 金币判到顶，
    回滚这批 0 样本、停止当日冒险学习；自动/只冒险不再派冒险，排班不读该标记。
  - **池深估计**：`advCapObserved` 优先（到顶时记当日 `adv_gold`），没观测过用 5375 先验；
    未判到顶前 `max(cap - adv_gold, 每趟期望 × 20)` 作试探余量，判到顶归零；求解器用它收敛冒险批量。
  - **收益曲线**：每次学习追加 `rewardHistory`（key/样本数/金币均值/工分均值/时间），保留 200 点；
    诊断页用 SVG 折线展示最近 40 点。
  - **活池种子**：跨天滚动时，若上一日 `adv_gold>0` 且活池趟数（`adventure - adv_nogold_streak`，未到顶就是全部）
    ≥10，保存 `advEvLive = adv_gold / 活池趟数`；次日 `a*` 样本清空，目录/求解器用种子做开局期望。
    到顶后 `adv-capped` + `advPoolLeft=0` 是第二段；排班仍不读该标记。
  - **按 key 分线图**：诊断页收益曲线按最近 6 个 key 各画一条线，图例显示最新均值。
  - **冒险名字曲线**：每次冒险额外记 `adv:<名字>` 学习点（用于曲线/名字维度），
    `a<时长>` 仍负责定价与到顶回滚；真实耗时按名字记 `advTripSamples`（完成样本 ≥3 才用，
    召回趟只摊时间不计完成），求解器 `cycleMin` 优先用实测。
  - **DayPlanner rate**：`PetDayRate` 完整迁移 courseRate/jobRate/adventureRate：
    金币按 40/属性、工分 0.2、冒险基线 0.5、体力 0.1/清洁 0.04，扣成本后取最高。
- **系统通知**：浏览器 Notification API。诊断/关于页开启后，新召回/被雇/疲劳/火花提醒会弹系统通知；
  已通知的 `id|incident` 存在 localStorage 去重。**页面需保持打开**，没有做 Service Worker/Web Push。

### 3.8 轮转 / 节奏 / 火花排序（本轮）

- **AdvPace 7 天窗口**：`advTripSamples` 改为 `名字|epochDay` 分桶，只统计最近 7 天；
  完成样本 ≥3 才取“每完成一趟真实耗时”，最多 96 桶。召回/未结算趟只摊时间、不计完成。
- **StudyRotation**：`balancedStudy` 开启后按 力量→智力→魅力 轮转；本轮属性取轮转顺序里
  第一个有课的属性，派出后指针跳到实际属性的下一个；随机属性课/排班步不动指针。指针跨天保留。
- **ShortAdventurePace**：≤300 秒冒险两次之间至少隔 `shortAdvGapSeconds`（默认 20s）；
  连续失败/未确认按 1→2→4→8→16→30 分钟退避，成功清零；跨天重置。
- **SparkPolicy**：按「待重燃 gap 从大到小 → 已点亮连续天数从大到小 → 上次互动日 → 名册顺序」
  排序；今日失败进 `sparkSkipToday`，成功进 `sparkPokedToday`/`sparkLastPokedDay`；
  `atRisk` 断火提醒、21:00 后今晚断火提醒（结合 0x985e 被踩明细），火花页显示最近 7 天历史。
  - **独立黑名单** `sparkBlacklist`：不踩/不回踩/不提醒，与 PK 拉黑 `pkExcludedUins` 完全分开；
    火花页支持逐人拉黑/解除 + **批量文本编辑**（QQ 号或完整好友池昵称，每行/空格/逗号分隔，最多 500 人；
    昵称按 `GET /pet/friends` 的好友池匹配；好友池写入 `friendRoster` 缓存（TTL 6h，
    可由 `friendRosterRefreshMinutes` 控制，界面「刷新好友池」可强制 `?refresh=1`），离线时回退缓存。
  - 好友本地备注/分组：`friendMeta`（协议不提供），火花页「好友备注/分组」可编辑、导出 CSV、
    导入 CSV；导入的 uin 不在缓存时会一并写入 `friendRoster`。
  - 分组批处理：按 `group` 批量补踩/拉黑/解除；备注/分组保存后立即反映到好友池接口。
  - **好友断火历史** `sparkFriendHistory`：按天快照每个好友的阶段/连续天数/gap/是否 atRisk，
    **只保留最近 50 行**；火花页可按昵称/QQ 号搜索，并可切换「仅断火」；当前筛选结果可导出 CSV。
  - `sparkReturnEnabled` 回踩非好友访客。
- **全局任务间隔**：`taskGapSeconds`（默认 10s）在每次结算/召回后生效，所有任务（含 PK）都要等；
  短冒险的 `shortAdvGapSeconds` 仍叠加。

### 3.9 分组批处理 / 远程暂停 / PWA（本轮）

- **按分组批处理**：好友备注里的 group 在火花页可选中，批量执行「本组补踩 / 本组拉黑 / 本组解除」；
  补踩走后端 `POST /pet/spark/poke-batch`，一次最多 500 人。
- **远程暂停**：`POST /pet/pause {minutes,reason}` 写 `pausedUntilMs`；暂停期间 runner 不发任何包，
  直接睡到解除/到期。服务端拿不到 Android 息屏状态，所以这是手动暂停替代。
- **PWA/Service Worker**：`public/sw.js` 缓存应用壳、接管导航回退、点通知聚焦窗口；
  页面通知优先走 `registration.showNotification`。仍不是 Web Push（没有 VAPID 订阅）。

## 5. 配置与安全默认值

- `enabled`：总开关（默认 `true`；调度器仍受在线窗口与长连接约束）。不希望某账号自动执行时，
  在控制台关闭或 `PUT /pet/config {"enabled":false}`；进程级还可以用 `AUTOSININ_PET_ENABLED=false` 整体停掉节拍器。
- `allowPaidActions=false`：**付费/点券动作硬锁**。
- 金币直购（饼干/香皂）同时受 `reserveGold` 与 `dailySpendCapGold` 约束；模块支出单独记账。
- `recallAtProgress=0.71`：只对**确认被雇的外部打工**召回；`recallExternalOn=true` 才允许对“不是本模块开的打工”（含用户亲手开的）直接召回。
  旧字段 `recallExternalOnly` 仅保留兼容，运行时不再使用。
- `weatherGuard`：冒险进度出现“天色不对”时提前召回，避免整趟零金币。
- `friendEnabled` / `likeBackEnabled` 默认 **false**：多人服务端不默认替账号向好友发写包，需在控制台显式开启。
- 写失败 `Ban state/forbid write` → 15 分钟起指数冷却（封顶 6 小时），到期自动重探；
  语义性连拒 3 次当天跳过。
- 新增召回口径：`recallEnabled`（总开关）、`recallExternalOn`（默认 false，只认 0x994a 确认的被雇）、
  `recallMode`（best_split/immediate）、`settleClaimOn`（是否发 action=1000）。
- 雇佣：`autoHireFriend`、`hireMaxPerDay`、`hireProbeLimit`。
- 好友照顾：`friendCareEnabled`、`friendCareFloor`、`friendCareMaxPerDay`、
  `friendOneClickEnabled`、`friendOneClickMaxPerDay`、`feedPushEnabled`。
- 杂事：`sparkEnabled`/`sparkPerRound`/`sparkMaxPerDay`、`hiredPollEnabled`、
  `diaryLikeEnabled`/`diaryLikeTailDays`。
- PK：`pkEnabled`/`pkMaxPerDay`/`pkMarginPct`/`pkChancePercent`。
- 排班：`schedule.enabled`/`schedule.wrap`/`schedule.steps[]`/`schedule.rules[]`；
  配置更新对 `schedule` 做浅层深合并，只传 `{enabled:false}` 不会清空 steps/rules。
- 收益学习无单独配置，随结算自动累积；系统通知在浏览器端开启。
- 关页通知：`notifyWebhookEnabled`/`notifyWebhookUrl`，新提醒 POST JSON `{"text":"..."}` 到 Bark/ntfy/自建转发。
- 排班/节奏：`balancedStudy`、`shortAdvGapSeconds`、`taskGapSeconds`、`sparkReturnEnabled`、`sparkTonightAtMin`、
  `friendRosterRefreshMinutes`（好友池缓存刷新间隔，0=不自动刷新）。
- PK：`pkBlacklistOnLoss`；暂停：`nightPauseEnabled`/`nightStartMin`/`nightEndMin`；`payTiredMinutes`。

## 6. 未迁移 / 明确不支持

| 原模块 | 处理 |
| --- | --- |
| `AutoqqpetApplication` / `hook/*` / `keepalive/*` / `ui/*` / `res/*` / `META-INF/xposed` | 不迁移（宿主/UI 层） |
| `ModulePrefs` / `PrefsXml` / `Store` 的 UI 同步与文件锁 | 由 `PetLedgerStore` + SQLite 替代 |
| `JobCatalog`（跨进程目录搬运/下拉框编码） | 服务端不需要；目录每轮实时读服务器 |
| `RewardAdApi` / `AdHistorySweeper` | 服务端无宿主广告播放能力，**不伪造曝光**；`PetAdRewardApi` 保留能力声明与 rewardItem 纯函数 |
| `PayMonitor` 的付费探测 | 直接硬锁，不提供付费分支（疲劳/实收另见 `PetPayMonitor`） |
| 雇佣好友打工 | 已迁移简化版：复用当天雇佣、0x9875 探可雇、按探测顺序换人、被拒回退自己开工、每日上限。未迁移 `HirePolicy` 的加成排名/目标职业匹配 |
| 好友代照顾 | 已迁移简化版：一键照顾优先，否则代喂/代洗 + 可选 `feedPush`、每日上限/阈值。未迁移黑白名单/每轮 shuffle |
| 火花互踩 | 已迁移：完整 0x9b87 名册缓存、排序、失败跳过、断火/今晚提醒、7 天历史、单人补踩 |
| 日记点赞 | 已迁移：最近 N 天、每天一次 |
| 被雇通知轮询 | 已迁移：每 10 分钟拉 0x994a 记新通知；召回时另行确认 |
| `StartClaim` / 未确认写 | 已迁移：开工前认领、0x975a 领回、0x9876 短任务补领 |
| `ShortAdventurePace` / 全局任务间隔 | 已迁移：短冒险最小间隔 + 指数退避 + `taskGapSeconds` 全局任务间隔 |
| `StudyRotation` | 已迁移：均衡学习力量→智力→魅力轮转，指针跨天保留 |
| `SparkPolicy` / `SparkTonight` | 已迁移：排序、失败跳过/上次互动、断火/今晚提醒、独立黑名单、7 天日汇总 + 好友断火历史、回踩访客 |
| `AdvPace` | 已迁移：按名字 × 天分桶的 7 天窗口、完成样本 ≥3、最多 96 桶 |
| `Schedule` / `DayPlanner` / `SchedulePlanner` 排班引擎 | 已迁移：顺序/次数/分钟/无限/循环/停止 + 例外规则 + 组/时长钉选 + `PetDayRate` 完整 rate |
| PK | 已迁移：概率触发、战力门槛、称号判输赢、奖励/计数、输后拉黑、历史/胜率、解除拉黑 |
| 日报/诊断 | 已迁移：今日/昨日/最近 30 天、诊断页、宠物流水 |
| `PauseGate` | 已迁移夜间暂停；未迁移息屏暂停（服务端无 Android 屏幕状态） |
| `PayMonitor` | 已迁移疲劳线/实收降幅纯逻辑；未迁移目录峰值学习 |
| `Alerts` | 已迁移站内提醒/划掉 + 浏览器通知 + 关页 webhook；未迁移 Web Push |

| 收益学习 | 已迁移：sub/职业+时长键、满档还原、冒险 30 连 0 到顶回滚、池深估计、活池种子/两段、按 key 分线图、`adv:<名字>` 曲线、名字实测耗时 |
| 系统通知 | 浏览器 Notification（页面需打开）+ 关页 webhook；未迁移 Web Push/Service Worker |
| 其余宿主 UI | 未迁移 |
| 广告加速、点券/付费礼包 | 默认关闭/硬锁 |

## 7. 验证

```bash
# 协议解析/编解码/ petId 自愈
./gradlew :server:test --tests 'io.github.luna.autosinin.protocol.pet.*'

# 状态机/风控/决策/调度/单轮闭环（含内存假服务器）
./gradlew :server:test --tests 'io.github.luna.autosinin.server.pet.*'

# 全量
./gradlew test

# 前端
cd web && npm run build
```

真实环境还需：账号已通过 Android 协议登录、`AUTOSININ_SIGN_URL` 可用、当前时间位于该账号的
随机在线窗口内（或手动触发时能临时建连）。手动触发不受窗口限制（这是显式操作），
但只有长连接就绪时才会真正发包；离线时会在 `task_runs` 里留一条“未执行”记录。`PetCycleRunner` 的探针入口是
`POST /api/accounts/{uin}/pet/run`，结果看 `GET /api/runs?uin=...` 与客户端日志。
