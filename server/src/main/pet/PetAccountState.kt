package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.PetParsers
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 单账号当日宠物状态（替代原项目 `DailyStore` / `Store` 中协议执行所需的那部分）。
 * 按 uin 存进 AccountLedger 的 kv_state：`pet.state.<uin>`。
 */
@Serializable
data class PetAccountState(
    val version: Int = 1,
    val petId: String = "",
    val petName: String = "",
    val day: String = "",

    val values: PetValuesSnapshot = PetValuesSnapshot(),
    val valuesAtMs: Long = 0,
    val strength: Long = 0,
    val intel: Long = 0,
    val charm: Long = 0,
    /** 三属性最近一次读数时刻（每 6 小时刷一次，0=从未读）。 */
    val attributesAtMs: Long = 0,
    val dailyExpToday: Long = 0,
    val dailyExpCap: Long = 0,
    val dailyExpAtMs: Long = 0,

    /** 当日基线：用于求解器“不亏损”约束与手动消费校正（-1 表示今日尚未读到过）。 */
    val dayStartGold: Long = -1L,
    val lastObservedGold: Long = 0,
    /** 今日金币曲线采样点（≥10 分钟或变动≥50 记一点，最多 160 点）。 */
    val goldCurve: List<PetGoldPoint> = emptyList(),
    /** 当日累计模块支出（预算/日上限用）。 */
    val moduleSpendGold: Long = 0,
    /** 上次观测金币以来的模块支出（基线校正用，观测后清零）。 */
    val selfSpendSinceObserved: Long = 0,

    /** 当日计数器：feed / bath / work / study / adventure / mail_claim / checkin / daily_item / vip / friend_visit... */
    val counters: Map<String, Int> = emptyMap(),
    /** 当日奖励累计（名称 → 数量）。 */
    val rewardsToday: Map<String, Long> = emptyMap(),
    /** 已结算的 storyId（有上限，避免无限增长）。 */
    val settledStoryIds: List<String> = emptyList(),
    /** 今日本模块开出的 storyId 台账（判断“是不是自家任务”的唯一依据）。 */
    val startedStoryIds: List<String> = emptyList(),
    /** 今日已计入次数/时长的 storyId（防重复计数）。 */
    val countedStoryIds: List<String> = emptyList(),
    /** 已认领过的金币袋 id。 */
    val claimedCoinBags: List<String> = emptyList(),

    val pending: PetPendingStory? = null,
    /** 开工已发出但还没拿到 storyId 时的认领（10 分钟窗口，状态读回来时领回自家任务）。 */
    val startClaim: PetStartClaim? = null,
    /** 0x994a 通知绑定：noticeKey -> storyId；一条通知一生只认一份工。 */
    val hiredNoticeBinds: Map<String, String> = emptyMap(),
    val lastHiredPollAtMs: Long = 0,
    val recallNotifiedStoryId: String = "",
    val feedBanUntilMs: Long = 0,
    val bathBanUntilMs: Long = 0,
    val feedFailCount: Int = 0,
    val bathFailCount: Int = 0,

    val fatigueMinutes: Int = 0,
    val hiresToday: Int = 0,
    val activeHire: PetHireRef? = null,
    /** PK 拉黑名单（原互动名单的 PK 口径；这里只存 PK 排除）。 */
    val pkExcludedUins: List<String> = emptyList(),
    /** 最近 PK 记录，最多 50 条。 */
    val pkHistory: List<PetPkRecord> = emptyList(),
    /** 当前提醒（可划掉；按 id+incident 去重）。 */
    val alerts: List<PetAlert> = emptyList(),
    /** 已划掉的 id|incident。 */
    val dismissedAlerts: List<String> = emptyList(),
    /** 收益学习：key→样本（原 DailyStore.reward_avg；最多 128 项）。 */
    val rewardSamples: Map<String, PetRewardSample> = emptyMap(),
    /** 完整好友池缓存（昵称导入/离线回退）；成功读池时替换。 */
    val friendRoster: List<PetFriendRef> = emptyList(),
    val friendRosterAtMs: Long = 0,
    /** 好友本地备注/分组（读池不覆盖）。 */
    val friendMeta: Map<String, PetFriendMeta> = emptyMap(),
    /** 最近一次冒险到顶观测的当日金币累计；跨天保留，用于估池深。0=未观测。 */
    val advCapObserved: Int = 0,
    /** 昨日“活池”每趟实收种子（跨天结算，a* 样本当日重开时开局用）。0=没样本。 */
    val advEvLive: Double = 0.0,
    /** 收益学习曲线：最近 200 个学习点。 */
    val rewardHistory: List<PetRewardPoint> = emptyList(),
    /** 冒险按名字的真实耗时样本（原 AdvPace：派发→结案；未结算趟只摊时间不计完成）。 */
    val advTripSamples: Map<String, PetTripSample> = emptyMap(),
    /** 短冒险节奏（原 ShortAdventurePace）：上次开工时刻/连续失败/退避到。 */
    val shortAdvLastSentAtMs: Long = 0,
    val shortAdvFails: Int = 0,
    val shortAdvBackoffUntilMs: Long = 0,
    /** 上一件任务结束（结算/召回）时刻，用于全局任务间隔。 */
    val lastTaskEndAtMs: Long = 0,
    /** 远程/手动暂停到（0=未暂停）；服务端没有 Android 息屏状态，用这个替代手动暂停。 */
    val pausedUntilMs: Long = 0,
    val pauseReason: String = "",
    /** 均衡学习轮转指针（跨天保留）。 */
    val studyRotationNext: Int = 0,
    /** 火花名册缓存（原 SparkPolicy roster）。 */
    val sparkRoster: List<PetSparkSnapshot> = emptyList(),
    val sparkRosterAtMs: Long = 0,
    val sparkPokedToday: List<String> = emptyList(),
    val sparkSkipToday: List<String> = emptyList(),
    val sparkLastPokedDay: Map<String, Int> = emptyMap(),
    /** 火花每日历史（最近 30 天）。 */
    val sparkHistory: List<PetSparkDay> = emptyList(),
    /** 火花好友断火历史（按天快照，最多 1000 行）。 */
    val sparkFriendHistory: List<PetSparkFriendHistory> = emptyList(),
    /** 今日各类任务累计分钟（学习/打工/冒险），供「今天」的时长构成条使用。 */
    val minutesByKind: Map<String, Int> = emptyMap(),
    /** 今日时间线（最近 60 条）。 */
    val timeline: List<PetTimelineEvent> = emptyList(),

    // —— 自定义排班 ——
    val scheduleCursor: Int = 0,
    val scheduleRound: Int = 0,
    val scheduleStepCount: Map<String, Int> = emptyMap(),
    val scheduleStepMinutes: Map<String, Int> = emptyMap(),
    val scheduleFinished: Boolean = false,
    /** 昨日日报（跨天时由旧状态生成）。 */
    val yesterdayReport: PetDayReport? = null,
    /** 最近 30 天日报（跨天追加；诊断页画多日趋势）。 */
    val reportHistory: List<PetDayReport> = emptyList(),

    val nextWakeAtMs: Long = 0,
    val lastCycleAtMs: Long = 0,
    val lastFriendCycleAtMs: Long = 0,
    val lastFriendCareAtMs: Long = 0,
    val lastSparkAtMs: Long = 0,
    val lastNoticePollAtMs: Long = 0,
    val lastNoticeAtMs: Long = 0,
    val lastMailCheckAtMs: Long = 0,
    val lastCoinBagScanAtMs: Long = 0,
    val windowWrappedDay: String = "",
    val lastAction: String = "",
    val lastOutcome: String = "",
    val lastError: String = "",
    val consecutiveFailures: Int = 0,

    // —— 1:1 还原原项目所需扩展状态（均有默认值，向后兼容旧存档） ——
    val ledger: List<PetLedgerRow> = emptyList(),
    val unconfirmedIntent: PetUnconfirmedIntent? = null,
    /** 今日所选好友在某职业各时长的雇佣加成上限："careerType:durationMin" -> cap。 */
    val hireBonusCaps: Map<String, Int> = emptyMap(),
    /** 今日首读每小时收益×100（PayMonitor 降效展示用）。 */
    val payFirstRateX100: Map<String, Int> = emptyMap(),
    /** 当日命中服务器疲劳文案的档位（subEventType -> 原文）。 */
    val fatigueTextSubs: Map<Long, String> = emptyMap(),
    /** 历史结算广告已处理 storyId（已领/服务器已拒），防重复补领。 */
    val adSweepDoneIds: List<String> = emptyList(),
    /** 历史结算广告待补 storyId 队列（断点续扫）。 */
    val adSweepPendingIds: List<String> = emptyList(),
    /** 历史广告扫描《出门记录》时间戳游标（ms）。 */
    val adSweepCursorMs: Long = 0L,
    /** 上一段历史广告扫描是否已扫完。 */
    val adSweepScanDone: Boolean = false,
    /** 金币袋当日触发上限/限流熔断标记（跨日自动清零）。 */
    val coinBagBlockedToday: Boolean = false,
    /** 普通好友互动单人连续失败 3 次后当日自动跳过名单。 */
    val friendAutoSkipToday: List<String> = emptyList(),
    /** 普通好友互动当日连续失败计数（uin -> fails）。 */
    val friendFailCounts: Map<String, Int> = emptyMap(),
    /** 开工被服务器拒绝的同码连续计数（30s→60s→120s→300s→600s 退避）。 */
    val startRejectCode: Int = 0,
    val startRejectStreak: Int = 0,
    /** 好友战力缓存（petId -> 战力+时间戳，6 小时 TTL）。 */
    val friendPowerCache: Map<String, PetCachedPower> = emptyMap(),
    /** 火花独立失败退避（5→10→20→40→60 分钟）。 */
    val sparkBackoffUntilMs: Long = 0,
    val sparkBackoffFails: Int = 0,
    val lastSparkListAtMs: Long = 0,
    val lastSparkTonightAtMs: Long = 0,
    val sparkTonightKey: String = "",
    val sparkTonightSent: Boolean = false,
    val sparkTonightChecked: Boolean = false,
    val sparkTonightNoDataLogged: Boolean = false,
    /** 今日已摸好友去重集与上次摸好友时刻。 */
    val patToday: List<String> = emptyList(),
    val lastPatAtMs: Long = 0,
    /** 出门记录对账与长任务中途降效复查节流。 */
    val lastHistorySyncAtMs: Long = 0,
    val lastPayRecheckAtMs: Long = 0,
    /** 5:00 游戏日目录结构持久化缓存。 */
    val catalogCache: PetCatalogCache? = null,

    /** 最近一次目录读数快照，只给排班编辑器选条目用。 */
    val catalog: PetCatalogSnapshot = PetCatalogSnapshot(),
) {
    fun count(key: String): Int = counters[key] ?: 0

    /**
     * 旧版本状态迁移：v1 没有 startedStoryIds/countedStoryIds，但开工时已经计过数。
     * 升级时把“正在跑的自家任务”补进台账并视为已计数，避免结算时重复 +1。
     */
    fun migrated(): PetAccountState {
        if (version >= 2) return this
        var next = copy(version = 2)
        val active = pending
        if (active != null && active.storyId.isNotEmpty() && !active.external) {
            next = next.markMine(active.storyId)
            if (active.storyId !in next.countedStoryIds) {
                next = next.copy(countedStoryIds = (next.countedStoryIds + active.storyId).takeLast(MAX_COUNTED_IDS))
            }
        }
        return next
    }

    fun bump(key: String, delta: Int = 1): PetAccountState =
        copy(counters = counters + (key to (count(key) + delta).coerceAtLeast(0)))

    fun addRewards(rewards: Map<String, Long>): PetAccountState {
        if (rewards.isEmpty()) return this
        val merged = normalizedRewards().toMutableMap()
        rewards.forEach { (k, v) ->
            if (v == 0L) return@forEach
            val clean = PetParsers.cleanRewardName(k) ?: return@forEach
            merged[clean] = (merged[clean] ?: 0L) + v
        }
        return copy(rewardsToday = merged)
    }

    /** 归一口径后的今日实收（存量脏名/变体名折回本体并滤掉不合规条目）。 */
    fun normalizedRewards(): Map<String, Long> {
        if (rewardsToday.isEmpty()) return emptyMap()
        val folded = LinkedHashMap<String, Long>()
        rewardsToday.forEach { (k, v) ->
            if (v == 0L) return@forEach
            val clean = PetParsers.cleanRewardName(k) ?: return@forEach
            folded[clean] = (folded[clean] ?: 0L) + v
        }
        return folded
    }

    /** 是否已有今日起始金币基线（兼容旧存档 dayStartGold==0 且未观测过的情况）。 */
    fun hasGoldBaseline(): Boolean =
        dayStartGold > 0L || (dayStartGold == 0L && (valuesAtMs > 0L || lastObservedGold > 0L))

    /** 对外暴露的今日起始金币；-1 表示今天尚未读到过（对齐 Autoqqpet）。 */
    fun effectiveGoldStart(): Long = if (hasGoldBaseline()) dayStartGold else -1L

    /** 今日金币净变化；尚未建立基线或未观测到余额时为 0（对齐 Autoqqpet）。 */
    fun goldDelta(endGold: Long = values.gold.roundToLong()): Long {
        val start = effectiveGoldStart()
        val hasObservedNow = valuesAtMs > 0L || lastObservedGold > 0L || endGold > 0L
        return if (start >= 0L && endGold >= 0L && hasObservedNow) endGold - start else 0L
    }

    fun addEvent(event: PetTimelineEvent): PetAccountState =
        copy(timeline = (timeline + event).takeLast(MAX_TIMELINE))

    /** 按 storyId 只计一次：返回 (新状态, 是否真的计入)。 */
    fun countTaskOnce(storyId: String, kind: String, minutes: Int): Pair<PetAccountState, Boolean> {
        if (storyId.isEmpty() || storyId in countedStoryIds) return this to false
        var next = bump(kind).copy(countedStoryIds = (countedStoryIds + storyId).takeLast(MAX_COUNTED_IDS))
        if (minutes > 0) {
            next = next.copy(minutesByKind = next.minutesByKind + (kind to ((next.minutesByKind[kind] ?: 0) + minutes)))
            if (kind == "study" || kind == "work") next = next.copy(fatigueMinutes = next.fatigueMinutes + minutes)
        }
        return next to true
    }

    fun inLedger(storyId: String): Boolean = storyId.isNotEmpty() && ledger.any { it.storyId == storyId }

    /** 写入统一台账（按 storyId 去重），并同步计数/分钟/疲劳，保持与现有展示接口兼容。 */
    fun upsertLedgerRow(
        storyId: String,
        kind: String,
        startMs: Long,
        durationSec: Long,
        stepId: String = "",
        stepRound: Int = scheduleRound,
        reconciled: Boolean = false,
    ): PetAccountState {
        if (storyId.isEmpty() || inLedger(storyId)) return this
        val row = PetLedgerRow(
            storyId = storyId,
            kind = kind,
            startMs = startMs,
            durationSec = durationSec.coerceAtLeast(0L),
            stepId = stepId,
            stepRound = stepRound,
            reconciled = reconciled,
        )
        val minutes = if (kind == "adventure") {
            ((durationSec + 30L) / 60L).toInt().coerceAtLeast(0)
        } else {
            ((durationSec + 59L) / 60L).toInt().coerceAtLeast(0)
        }
        val (counted, _) = countTaskOnce(storyId, kind, minutes)
        return counted.copy(ledger = (counted.ledger + row).takeLast(MAX_LEDGER_ROWS))
    }

    /** 结算被拒时标记台账行为 rejected，并回滚今日计数、分钟、疲劳及当前轮排班步进度。 */
    fun markLedgerRejected(storyId: String): PetAccountState {
        if (storyId.isEmpty()) return this
        val idx = ledger.indexOfFirst { it.storyId == storyId && !it.rejected }
        if (idx < 0) return this
        val row = ledger[idx]
        val updatedLedger = ledger.toMutableList().apply { this[idx] = row.copy(rejected = true) }
        val minutes = if (row.kind == "adventure") {
            ((row.durationSec + 30L) / 60L).toInt().coerceAtLeast(0)
        } else {
            ((row.durationSec + 59L) / 60L).toInt().coerceAtLeast(0)
        }
        var next = copy(
            ledger = updatedLedger,
            counters = counters + (row.kind to (count(row.kind) - 1).coerceAtLeast(0)),
            minutesByKind = minutesByKind + (row.kind to ((minutesByKind[row.kind] ?: 0) - minutes).coerceAtLeast(0)),
            fatigueMinutes = if (row.kind == "study" || row.kind == "work") {
                (fatigueMinutes - minutes).coerceAtLeast(0)
            } else fatigueMinutes,
        )
        if (row.stepId.isNotEmpty() && row.stepRound == scheduleRound) {
            next = next.copy(
                scheduleStepCount = next.scheduleStepCount + (row.stepId to ((next.scheduleStepCount[row.stepId] ?: 0) - 1).coerceAtLeast(0)),
                scheduleStepMinutes = next.scheduleStepMinutes + (row.stepId to ((next.scheduleStepMinutes[row.stepId] ?: 0) - minutes).coerceAtLeast(0)),
            )
        }
        return next
    }

    /** 召回或提前结算时，把台账行时长修正为实际经过秒数（同时回拨 minutesByKind 差值）。 */
    fun updateLedgerDuration(storyId: String, actualSec: Long): PetAccountState {
        if (storyId.isEmpty()) return this
        val idx = ledger.indexOfFirst { it.storyId == storyId && !it.rejected }
        if (idx < 0) return this
        val row = ledger[idx]
        val clamped = actualSec.coerceAtLeast(0L)
        if (row.durationSec == clamped) return this
        val oldMin = if (row.kind == "adventure") ((row.durationSec + 30L) / 60L).toInt() else ((row.durationSec + 59L) / 60L).toInt()
        val newMin = if (row.kind == "adventure") ((clamped + 30L) / 60L).toInt() else ((clamped + 59L) / 60L).toInt()
        val delta = newMin - oldMin
        val updatedLedger = ledger.toMutableList().apply { this[idx] = row.copy(durationSec = clamped) }
        val nextMinutes = if (delta != 0) {
            minutesByKind + (row.kind to ((minutesByKind[row.kind] ?: 0) + delta).coerceAtLeast(0))
        } else {
            minutesByKind
        }
        return copy(ledger = updatedLedger, minutesByKind = nextMinutes)
    }

    data class TodayTally(
        val study: Int = 0,
        val work: Int = 0,
        val adventure: Int = 0,
        val studyMinutes: Int = 0,
        val workMinutes: Int = 0,
        val adventureMinutes: Int = 0,
    ) {
        fun minutesByKind(): Map<String, Int> = mapOf(
            "study" to studyMinutes,
            "work" to workMinutes,
            "adventure" to adventureMinutes,
        )
    }

    /**
     * 对齐原项目 `TodayTally`：从统一台账现算今日「已完成」的学习/打工/冒险次数与分钟数。
     *  - 按 storyId + 同种类 <90s 且时间段重叠双重去重；
     *  - 过滤被拒行与进行中行（当前 pending 或 startMs + durationSec * 1000 > nowMs）；
     *  - 跨零点任务只计落入今日 00:00 之后的部分；
     *  - 先按秒累加再统一 `/ 60` 转分钟，避免单趟进位虚增。
     *  - 台账为空时回退到 counters / minutesByKind（兼容旧存档与单测）。
     */
    fun todayTally(nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): TodayTally {
        if (ledger.isEmpty()) {
            return TodayTally(
                study = count("study"),
                work = count("work"),
                adventure = count("adventure"),
                studyMinutes = minutesByKind["study"] ?: 0,
                workMinutes = minutesByKind["work"] ?: 0,
                adventureMinutes = minutesByKind["adventure"] ?: 0,
            )
        }
        val dayStartMs = runCatching {
            if (day.isNotBlank()) LocalDate.parse(day).atStartOfDay(zone).toInstant().toEpochMilli() else 0L
        }.getOrDefault(0L)

        val seenIds = HashSet<String>()
        val kept = ArrayList<PetLedgerRow>()
        for (row in ledger.sortedBy { it.startMs }) {
            if (row.rejected) continue
            if (row.kind != "study" && row.kind != "work" && row.kind != "adventure") continue
            if (row.storyId.isNotEmpty() && !seenIds.add(row.storyId)) continue
            val rowEnd = row.startMs + row.durationSec.coerceAtLeast(0L) * 1000L
            if (row.startMs > 0L && kept.any { prev ->
                    val prevEnd = prev.startMs + prev.durationSec.coerceAtLeast(0L) * 1000L
                    prev.kind == row.kind &&
                        abs(prev.startMs - row.startMs) < 90_000L &&
                        prev.startMs < rowEnd &&
                        row.startMs < prevEnd
                }
            ) continue
            kept += row
        }

        val activeId = pending?.storyId.orEmpty()
        var st = 0
        var wk = 0
        var adv = 0
        var stSec = 0L
        var wkSec = 0L
        var advSec = 0L
        for (row in kept) {
            val durSec = row.durationSec.coerceAtLeast(0L)
            val endMs = if (row.startMs > 0L) row.startMs + durSec * 1000L else 0L
            if (row.storyId.isNotEmpty() && row.storyId == activeId) continue
            if (row.storyId !in settledStoryIds && row.startMs > 0L && endMs > nowMs) continue
            val effectiveSec = if (dayStartMs > 0L && nowMs >= dayStartMs && row.startMs in 1L until dayStartMs && endMs > dayStartMs) {
                ((endMs - dayStartMs) / 1000L).coerceIn(0L, durSec)
            } else {
                durSec
            }
            when (row.kind) {
                "study" -> { st++; stSec += effectiveSec }
                "work" -> { wk++; wkSec += effectiveSec }
                "adventure" -> { adv++; advSec += effectiveSec }
            }
        }
        // 兜底：若升级前旧上限（300）已把早上的学工/冒险行挤出 ledger，用 counters 回补已完成次数，避免显示成 0。
        val doneSt = (count("study") - if (pending?.kind == "study") 1 else 0).coerceAtLeast(0)
        val doneWk = (count("work") - if (pending?.kind == "work") 1 else 0).coerceAtLeast(0)
        val doneAdv = (count("adventure") - if (pending?.kind == "adventure") 1 else 0).coerceAtLeast(0)
        val finalSt = maxOf(st, doneSt)
        val finalWk = maxOf(wk, doneWk)
        val finalAdv = maxOf(adv, doneAdv)
        val stMin = if (st == 0 && finalSt > 0) (minutesByKind["study"] ?: 0) else (stSec / 60L).toInt()
        val wkMin = if (wk == 0 && finalWk > 0) (minutesByKind["work"] ?: 0) else (wkSec / 60L).toInt()
        val advMin = if (adv == 0 && finalAdv > 0) (minutesByKind["adventure"] ?: 0) else (advSec / 60L).toInt()
        return TodayTally(
            study = finalSt,
            work = finalWk,
            adventure = finalAdv,
            studyMinutes = stMin,
            workMinutes = wkMin,
            adventureMinutes = advMin,
        )
    }

    /** 结算补记：把未确认开工对应的台账行归属回原排班步。 */
    fun retagLedgerStep(storyId: String, stepId: String, round: Int = scheduleRound): PetAccountState {
        if (storyId.isEmpty() || stepId.isEmpty()) return this
        val idx = ledger.indexOfFirst { it.storyId == storyId && it.stepId.isEmpty() }
        if (idx < 0) return this
        val updated = ledger.toMutableList().apply {
            this[idx] = this[idx].copy(stepId = stepId, stepRound = round)
        }
        return copy(ledger = updated)
    }

    /** 排班换轮时把未完成步骤的台账行迁移到新一轮（对齐 DailyStore.retagStepRound）。 */
    fun retagStepRound(stepIds: Set<String>, nextRound: Int): PetAccountState {
        if (stepIds.isEmpty()) return this
        val updated = ledger.map { row ->
            if (!row.rejected && row.stepId in stepIds && row.stepRound == scheduleRound) {
                row.copy(stepRound = nextRound)
            } else row
        }
        return copy(ledger = updated)
    }

    fun attachLedgerRewards(storyId: String, rewards: Map<String, Long>): PetAccountState {
        if (storyId.isEmpty() || rewards.isEmpty()) return this
        val idx = ledger.indexOfFirst { it.storyId == storyId }
        if (idx < 0) return this
        val updated = ledger.toMutableList().apply { this[idx] = this[idx].copy(rewards = rewards) }
        return copy(ledger = updated)
    }

    /** 统一台账聚合某排班步在当前轮的完成次数与分钟（无台账行时回退旧计数器）。 */
    fun ledgerStepProgress(stepId: String, round: Int = scheduleRound): Pair<Int, Int>? {
        val rows = ledger.filter { !it.rejected && it.stepId == stepId && it.stepRound == round }
        if (rows.isEmpty()) return null
        val cnt = rows.size
        val mins = rows.sumOf { r ->
            if (r.kind == "adventure") ((r.durationSec + 30L) / 60L).toInt().coerceAtLeast(0)
            else ((r.durationSec + 59L) / 60L).toInt().coerceAtLeast(0)
        }
        return cnt to mins
    }

    fun isMine(storyId: String): Boolean = storyId.isNotEmpty() && storyId in startedStoryIds

    fun markMine(storyId: String): PetAccountState =
        if (storyId.isEmpty() || storyId in startedStoryIds) this
        else copy(startedStoryIds = (startedStoryIds + storyId).takeLast(MAX_STARTED_IDS))

    fun markSettled(storyId: String): PetAccountState {
        if (storyId.isEmpty() || storyId in settledStoryIds) return this
        val next = (settledStoryIds + storyId).takeLast(MAX_SETTLED_IDS)
        return copy(settledStoryIds = next)
    }

    /**
     * 冒险实收 + 到顶判定：正金币累计 adv_gold、连段清零；0 金币累计连段并喂 0 样本；
     * 有正收益后连续 30 趟 0 金币判到顶，回滚这批 0 样本并停止继续学习。
     * @return 新状态 + 本次是否刚判到顶
     */
    fun noteAdventureResult(minutes: Int, gold: Long, points: Long, nowMs: Long = 0L): Pair<PetAccountState, Boolean> {
        val dur = minutes.coerceAtLeast(1)
        val key = "a$dur"
        var next = this
        val total = if (gold > 0) count("adv_gold") + gold.toInt() else count("adv_gold")
        val streak = if (gold > 0) 0 else count("adv_nogold_streak") + 1
        next = next.copy(
            counters = next.counters + mapOf(
                "adv_gold" to total,
                "adv_nogold_streak" to streak,
            ),
        )
        var justCapped = false
        if (next.count("adv-capped") == 0 && total > 0 && streak >= ADV_NOGOLD_STREAK) {
            next = next.copy(
                counters = next.counters + ("adv-capped" to 1),
                advCapObserved = total,
            )
            next = next.rollbackAdventureZeros(dur, streak - 1)
            justCapped = true
        }
        // 未判到顶前（含 0 金币坏天气趟）照常喂样本；刚判到顶后不再喂（对齐 AutoRunner.noteAdventureGold）
        if (next.count("adv-capped") == 0) {
            next = next.learnReward(key, gold, points, 0, nowMs)
        }
        return next to justCapped
    }

    /** 到顶时把这批 0 金币样本从 a<时长> 均值里扣掉；只剩正收益样本时至少留 1 个。 */
    private fun rollbackAdventureZeros(minutes: Int, zeros: Int): PetAccountState {
        if (zeros <= 0) return this
        val key = "a${minutes.coerceAtLeast(1)}"
        val s = rewardSamples[key] ?: return this
        val n = (s.count - zeros).coerceAtLeast(if (s.gold > 0 || s.points > 0) 1 else 0)
        val newMap = when {
            n <= 0 && s.gold == 0L && s.points == 0L -> rewardSamples - key
            else -> rewardSamples + (key to s.copy(count = n))
        }
        return copy(rewardSamples = newMap)
    }

    private fun epochDay(): Long = runCatching {
        java.time.LocalDate.parse(day).toEpochDay()
    }.getOrDefault(0L)

    fun noteAdventureTrip(
        name: String,
        elapsedMs: Long,
        completed: Boolean,
        dayNumber: Long = epochDay(),
    ): PetAccountState {
        if (name.isBlank() || elapsedMs <= 0) return this
        val key = "$name|$dayNumber"
        val cur = advTripSamples[key] ?: PetTripSample()
        val merged = (advTripSamples + (key to cur.copy(
            dispatches = cur.dispatches + 1,
            completions = cur.completions + if (completed) 1 else 0,
            elapsedMs = cur.elapsedMs + elapsedMs,
        ))).entries.toList()
            .sortedBy { it.key.substringAfterLast('|').toLongOrNull() ?: 0L }
            .takeLast(96)
            .associate { it.key to it.value }
        return copy(advTripSamples = merged)
    }

    /** 7 天窗口内按名字的“每完成一趟真实耗时（分钟）”；完成样本 <3 返回 null。 */
    fun advTripMinutes(name: String, today: Long = epochDay()): Double? =
        advTripMinutesByName(today)[name]

    fun advTripMinutesByName(today: Long = epochDay()): Map<String, Double> {
        val floor = today - 6
        val sums = LinkedHashMap<String, LongArray>()
        for ((key, s) in advTripSamples) {
            val bar = key.lastIndexOf('|')
            if (bar <= 0) continue
            val dayNo = key.substring(bar + 1).toLongOrNull() ?: continue
            if (dayNo < floor || dayNo > today) continue
            val name = key.substring(0, bar)
            val a = sums.getOrPut(name) { longArrayOf(0, 0) }
            a[0] += s.completions
            a[1] += s.elapsedMs
        }
        return sums.mapNotNull { (name, a) ->
            if (a[0] >= 3) name to (a[1].toDouble() / a[0] / 60_000.0) else null
        }.toMap()
    }

    /** 记一次实收（允许 0 金币样本入账，供冒险真实 EV 计算与到顶回滚）；key 形如 w2<sub>/w2c<职业>t<时长>/h<sub>/a<时长>/s<sub>。 */
    fun learnReward(key: String, gold: Long, points: Long, attr: Long, nowMs: Long = 0L): PetAccountState {
        if (key.isBlank()) return this
        val cur = rewardSamples[key] ?: PetRewardSample()
        val updated = cur.copy(count = cur.count + 1, gold = cur.gold + gold, points = cur.points + points, attr = cur.attr + attr)
        val merged = (rewardSamples + (key to updated)).entries
            .sortedByDescending { it.value.count }
            .take(128)
            .associate { it.key to it.value }
        val history = if (nowMs > 0) {
            (rewardHistory + PetRewardPoint(
                key = key,
                count = updated.count,
                goldAvg = if (updated.count > 0) updated.gold / updated.count else 0,
                pointsAvg = if (updated.count > 0) updated.points / updated.count else 0,
                atMs = nowMs,
            )).takeLast(200)
        } else {
            rewardHistory
        }
        return copy(rewardSamples = merged, rewardHistory = history)
    }

    fun learnedGold(key: String, minSamples: Int = 2): Long? {
        val s = rewardSamples[key] ?: return null
        return if (s.count >= minSamples && s.gold > 0) s.gold / s.count else null
    }

    fun learnedGoldDouble(key: String, minSamples: Int = 2): Double? {
        val s = rewardSamples[key] ?: return null
        return if (s.count >= minSamples) s.gold.toDouble() / s.count else null
    }

    fun learnedPointsDouble(key: String, minSamples: Int = 2): Double? {
        val s = rewardSamples[key] ?: return null
        return if (s.count >= minSamples) s.points.toDouble() / s.count else null
    }

    /** 冒险在求解器里的定价期望（对齐 DailyStore.adventureEvGold）：今日 a<dur> 均值为正优先，否则回退昨日活池种子。 */
    fun adventureEvGold(durMin: Int): Double? =
        learnedGoldDouble("a${durMin.coerceAtLeast(1)}", minSamples = 2)?.takeIf { it > 0.0 }
            ?: advEvLive.takeIf { it > 0.0 }

    /** 挂一条提醒；同一 id+incident 被划掉过就不再挂。 */
    fun withAlert(id: String, text: String, nowMs: Long, level: String = "action", incident: String = ""): PetAccountState {
        val inc = incident.ifBlank { "d$day" }
        if ("$id|$inc" in dismissedAlerts) return this
        if (alerts.any { it.id == id && it.incident == inc && it.text == text }) return this
        val alert = PetAlert(id, level, text, nowMs, inc)
        return copy(alerts = (alerts.filterNot { it.id == id } + alert).takeLast(20))
    }

    /** 成功读到好友池后整体替换缓存（上限 2000）。 */
    fun withFriendMeta(uin: String, remark: String, group: String, nowMs: Long): PetAccountState {
        if (uin.isBlank()) return this
        val next = (friendMeta + (uin to PetFriendMeta(remark.trim().take(40), group.trim().take(40), nowMs)))
            .entries.toList().takeLast(2000).associate { it.key to it.value }
        return copy(friendMeta = next)
    }

    fun withFriendRoster(items: List<PetFriendRef>, nowMs: Long): PetAccountState {
        if (items.isEmpty()) return this
        val merged = items.filter { it.uin.isNotBlank() }
            .distinctBy { it.uin }
            .take(2000)
        return copy(friendRoster = merged, friendRosterAtMs = nowMs)
    }

    /** 用今天的好友火花快照替换旧快照；只保留最近 1000 行。 */
    fun withSparkFriendHistory(day: String, rows: List<PetSparkFriendHistory>): PetAccountState =
        copy(sparkFriendHistory = (sparkFriendHistory.filterNot { it.day == day } + rows).takeLast(1000))

    fun clearAlert(id: String): PetAccountState = copy(alerts = alerts.filterNot { it.id == id })

    fun dismissAlert(id: String): PetAccountState {
        val current = alerts.firstOrNull { it.id == id } ?: return this
        return copy(
            alerts = alerts.filterNot { it.id == id },
            dismissedAlerts = (dismissedAlerts + "${id}|${current.incident}").takeLast(200),
        )
    }

    /** 生成当日日报（控制台「诊断/昨日」使用）。 */
    fun report(endGold: Long = lastObservedGold, nowMs: Long = Long.MAX_VALUE): PetDayReport {
        val tally = todayTally(nowMs)
        val study = tally.study
        val work = tally.work
        val adventure = tally.adventure
        val start = effectiveGoldStart()
        val goldDelta = if (start >= 0L && endGold >= 0L) endGold - start else 0L
        val cleanRewards = normalizedRewards()
        val parts = ArrayList<String>()
        if (study > 0) parts += "学习${study}次/${tally.studyMinutes}分"
        if (work > 0) parts += "打工${work}次/${tally.workMinutes}分"
        if (adventure > 0) parts += "冒险${adventure}次/${tally.adventureMinutes}分"
        if (count("pk") > 0) parts += "PK${count("pk")}场(${count("pk_win")}胜${count("pk_loss")}负)"
        parts += "金币${if (goldDelta >= 0) "+" else ""}$goldDelta"
        return PetDayReport(
            day = day,
            study = study,
            work = work,
            adventure = adventure,
            pk = count("pk"),
            pkWin = count("pk_win"),
            pkLoss = count("pk_loss"),
            pkWinRate = run {
                val total = count("pk_win") + count("pk_loss")
                if (total == 0) 0 else (count("pk_win") * 100 / total)
            },
            studyMinutes = tally.studyMinutes,
            workMinutes = tally.workMinutes,
            adventureMinutes = tally.adventureMinutes,
            fatigueMinutes = fatigueMinutes,
            goldStart = start,
            goldEnd = endGold,
            goldDelta = goldDelta,
            rewards = cleanRewards,
            hires = count("hire"),
            friendCare = count("friend_care"),
            oneClick = count("friend_oneclick"),
            coinBags = count("coin_bag"),
            sparks = count("spark"),
            recalls = count("recall"),
            errors = count("error"),
            summary = parts.joinToString(" · "),
        )
    }

    /**
     * 跨天滚动：保留身份、进行中的任务与当日已结算集合，清零计数器/当日奖励/失败冷却/疲劳。
     * [currentGold] 是滚动时刻的余额，作为新一天的起始基线。
     */
    fun rolledTo(day: String, nowMs: Long, currentGold: Long = lastObservedGold, buildReport: Boolean = true): PetAccountState {
        if (this.day == day) return this
        val previousReport = if (buildReport) report(currentGold, nowMs) else null
        val oldCapped = count("adv-capped") > 0
        val advTrips = count("adventure")
        val liveTrips = if (oldCapped) (advTrips - count("adv_nogold_streak")).coerceAtLeast(0) else advTrips
        val advSeed = if (count("adv_gold") > 0 && liveTrips >= 10) {
            count("adv_gold").toDouble() / liveTrips
        } else {
            advEvLive
        }
        val hasStartGold = valuesAtMs > 0L || currentGold > 0L
        val nextStartGold = if (hasStartGold) currentGold.coerceAtLeast(0L) else -1L
        val nextCurve = if (hasStartGold) listOf(PetGoldPoint(nowMs, currentGold.coerceAtLeast(0L))) else emptyList()
        return copy(
            day = day,
            valuesAtMs = 0,
            dayStartGold = nextStartGold,
            lastObservedGold = currentGold.coerceAtLeast(0),
            goldCurve = nextCurve,
            moduleSpendGold = 0,
            selfSpendSinceObserved = 0,
            startedStoryIds = pending?.storyId?.takeIf { it.isNotEmpty() && it in startedStoryIds }?.let { listOf(it) } ?: emptyList(),
            countedStoryIds = pending?.storyId?.takeIf { it.isNotEmpty() && it in countedStoryIds }?.let { listOf(it) } ?: emptyList(),
            startClaim = null,
            hiredNoticeBinds = pending?.storyId?.takeIf { it.isNotEmpty() }?.let { sid ->
                hiredNoticeBinds.filterValues { it == sid }
            } ?: emptyMap(),
            lastHiredPollAtMs = 0,
            recallNotifiedStoryId = if (pending != null && recallNotifiedStoryId == pending.storyId) recallNotifiedStoryId else "",
            counters = emptyMap(),
            rewardsToday = emptyMap(),
            claimedCoinBags = emptyList(),
            feedBanUntilMs = 0,
            bathBanUntilMs = 0,
            feedFailCount = 0,
            bathFailCount = 0,
            fatigueMinutes = 0,
            hiresToday = 0,
            activeHire = null,
            alerts = emptyList(),
            dismissedAlerts = emptyList(),
            sparkRoster = emptyList(),
            sparkPokedToday = emptyList(),
            sparkSkipToday = emptyList(),
            coinBagBlockedToday = false,
            friendAutoSkipToday = emptyList(),
            friendFailCounts = emptyMap(),
            patToday = emptyList(),
            lastPatAtMs = 0,
            ledger = emptyList(),
            unconfirmedIntent = null,
            hireBonusCaps = emptyMap(),
            payFirstRateX100 = emptyMap(),
            fatigueTextSubs = emptyMap(),
            sparkTonightKey = "",
            sparkTonightSent = false,
            sparkTonightChecked = false,
            sparkTonightNoDataLogged = false,
            lastSparkTonightAtMs = 0,
            lastHistorySyncAtMs = 0,
            lastPayRecheckAtMs = 0,
            rewardHistory = emptyList(),
            shortAdvLastSentAtMs = 0,
            shortAdvFails = 0,
            shortAdvBackoffUntilMs = 0,
            lastTaskEndAtMs = 0,
            advEvLive = advSeed,
            rewardSamples = rewardSamples.filterKeys { !it.matches(Regex("a\\d+")) },
            sparkRosterAtMs = 0,
            minutesByKind = emptyMap(),
            timeline = emptyList(),
            scheduleCursor = 0,
            scheduleRound = 0,
            scheduleStepCount = emptyMap(),
            scheduleStepMinutes = emptyMap(),
            scheduleFinished = false,
            yesterdayReport = previousReport ?: yesterdayReport,
            reportHistory = if (previousReport == null) reportHistory else {
                (reportHistory.filterNot { it.day == previousReport.day } + previousReport)
                    .sortedBy { it.day }
                    .takeLast(30)
            },
            nextWakeAtMs = 0,
            lastFriendCycleAtMs = 0,
            lastFriendCareAtMs = 0,
            lastSparkAtMs = 0,
            lastNoticePollAtMs = 0,
            lastNoticeAtMs = lastNoticeAtMs,
            lastMailCheckAtMs = 0,
            startRejectCode = 0,
            startRejectStreak = 0,
            sparkBackoffUntilMs = 0L,
            sparkBackoffFails = 0,
            windowWrappedDay = if (windowWrappedDay == day) day else "",
            consecutiveFailures = 0,
            lastAction = "跨天重置 ${this.day}→$day @$nowMs",
        ).compacted()
    }

    /**
     * 长期运行容量兜底裁剪：将所有集合字段收敛到安全硬上限，防止单账号 JSON 体积无限膨胀。
     * 若全部字段已在上限内则直接返回 this（零分配）。
     */
    fun compacted(): PetAccountState {
        val withinBounds =
            settledStoryIds.size <= MAX_SETTLED_IDS &&
                startedStoryIds.size <= MAX_STARTED_IDS &&
                countedStoryIds.size <= MAX_COUNTED_IDS &&
                claimedCoinBags.size <= MAX_CLAIMED_BAGS &&
                timeline.size <= MAX_TIMELINE &&
                goldCurve.size <= MAX_GOLD_CURVE_POINTS &&
                ledger.size <= MAX_LEDGER_ROWS &&
                pkHistory.size <= MAX_PK_HISTORY &&
                pkExcludedUins.size <= MAX_PK_EXCLUDED &&
                alerts.size <= MAX_ALERTS &&
                dismissedAlerts.size <= MAX_DISMISSED_ALERTS &&
                rewardSamples.size <= MAX_REWARD_SAMPLES &&
                rewardHistory.size <= MAX_REWARD_HISTORY &&
                advTripSamples.size <= MAX_ADV_TRIP_SAMPLES &&
                friendRoster.size <= MAX_FRIEND_ROSTER &&
                friendMeta.size <= MAX_FRIEND_META &&
                sparkRoster.size <= MAX_SPARK_ROSTER &&
                sparkLastPokedDay.size <= MAX_SPARK_LAST_POKED &&
                sparkHistory.size <= MAX_SPARK_HISTORY &&
                sparkFriendHistory.size <= MAX_SPARK_FRIEND_HISTORY &&
                reportHistory.size <= MAX_REPORT_HISTORY &&
                adSweepDoneIds.size <= MAX_AD_SWEEP_DONE &&
                adSweepPendingIds.size <= MAX_AD_SWEEP_PENDING &&
                friendAutoSkipToday.size <= MAX_FRIEND_AUTO_SKIP &&
                friendFailCounts.size <= MAX_FRIEND_FAIL_COUNTS &&
                friendPowerCache.size <= MAX_FRIEND_POWER_CACHE
        if (withinBounds) return this
        return copy(
            settledStoryIds = settledStoryIds.takeLast(MAX_SETTLED_IDS),
            startedStoryIds = startedStoryIds.takeLast(MAX_STARTED_IDS),
            countedStoryIds = countedStoryIds.takeLast(MAX_COUNTED_IDS),
            claimedCoinBags = claimedCoinBags.takeLast(MAX_CLAIMED_BAGS),
            timeline = timeline.takeLast(MAX_TIMELINE),
            goldCurve = goldCurve.takeLast(MAX_GOLD_CURVE_POINTS),
            ledger = ledger.takeLast(MAX_LEDGER_ROWS),
            pkHistory = pkHistory.takeLast(MAX_PK_HISTORY),
            pkExcludedUins = pkExcludedUins.takeLast(MAX_PK_EXCLUDED),
            alerts = alerts.takeLast(MAX_ALERTS),
            dismissedAlerts = dismissedAlerts.takeLast(MAX_DISMISSED_ALERTS),
            rewardSamples = if (rewardSamples.size <= MAX_REWARD_SAMPLES) rewardSamples else rewardSamples.entries.toList().takeLast(MAX_REWARD_SAMPLES).associate { it.key to it.value },
            rewardHistory = rewardHistory.takeLast(MAX_REWARD_HISTORY),
            advTripSamples = if (advTripSamples.size <= MAX_ADV_TRIP_SAMPLES) advTripSamples else advTripSamples.entries.toList().takeLast(MAX_ADV_TRIP_SAMPLES).associate { it.key to it.value },
            friendRoster = friendRoster.take(MAX_FRIEND_ROSTER),
            friendMeta = if (friendMeta.size <= MAX_FRIEND_META) friendMeta else friendMeta.entries.toList().takeLast(MAX_FRIEND_META).associate { it.key to it.value },
            sparkRoster = sparkRoster.take(MAX_SPARK_ROSTER),
            sparkLastPokedDay = if (sparkLastPokedDay.size <= MAX_SPARK_LAST_POKED) sparkLastPokedDay else sparkLastPokedDay.entries.toList().takeLast(MAX_SPARK_LAST_POKED).associate { it.key to it.value },
            sparkHistory = sparkHistory.takeLast(MAX_SPARK_HISTORY),
            sparkFriendHistory = sparkFriendHistory.takeLast(MAX_SPARK_FRIEND_HISTORY),
            reportHistory = reportHistory.takeLast(MAX_REPORT_HISTORY),
            adSweepDoneIds = adSweepDoneIds.takeLast(MAX_AD_SWEEP_DONE),
            adSweepPendingIds = adSweepPendingIds.takeLast(MAX_AD_SWEEP_PENDING),
            friendAutoSkipToday = friendAutoSkipToday.takeLast(MAX_FRIEND_AUTO_SKIP),
            friendFailCounts = if (friendFailCounts.size > MAX_FRIEND_FAIL_COUNTS) {
                friendFailCounts.entries.toList().takeLast(MAX_FRIEND_FAIL_COUNTS).associate { it.key to it.value }
            } else friendFailCounts,
            friendPowerCache = if (friendPowerCache.size > MAX_FRIEND_POWER_CACHE) {
                friendPowerCache.entries.sortedByDescending { it.value.atMs }.take(MAX_FRIEND_POWER_CACHE).associate { it.key to it.value }
            } else friendPowerCache,
        )
    }

    companion object {
        const val MAX_SETTLED_IDS = 200
        const val MAX_CLAIMED_BAGS = 100
        const val MAX_TIMELINE = 60
        const val MAX_STARTED_IDS = 100
        const val MAX_COUNTED_IDS = 100
        const val MAX_GOLD_CURVE_POINTS = 160
        const val MAX_LEDGER_ROWS = 3000
        const val MAX_PK_HISTORY = 50
        const val MAX_PK_EXCLUDED = 500
        const val MAX_ALERTS = 20
        const val MAX_DISMISSED_ALERTS = 200
        const val MAX_REWARD_SAMPLES = 128
        const val MAX_REWARD_HISTORY = 200
        const val MAX_ADV_TRIP_SAMPLES = 96
        const val MAX_FRIEND_ROSTER = 2000
        const val MAX_FRIEND_META = 2000
        const val MAX_SPARK_ROSTER = 1000
        const val MAX_SPARK_LAST_POKED = 1000
        const val MAX_SPARK_HISTORY = 60
        const val MAX_SPARK_FRIEND_HISTORY = 500
        const val MAX_REPORT_HISTORY = 30
        const val MAX_AD_SWEEP_DONE = 1500
        const val MAX_AD_SWEEP_PENDING = 2000
        const val MAX_FRIEND_AUTO_SKIP = 500
        const val MAX_FRIEND_FAIL_COUNTS = 500
        const val MAX_FRIEND_POWER_CACHE = 500
    }
}
