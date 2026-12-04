package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.PetParsers
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.PetResult
import io.github.luna.autosinin.protocol.pet.api.PetApis
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter

/** 宠物每日领取（签到/信箱/道具/日记点赞/VIP礼包/金币袋）与自身照料（喂食/洗澡/补货）。 */
internal class PetCareAndClaims(private val env: PetRunnerEnv) {

    fun runDailyClaims(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        var state = stateIn

        if (cfg.checkinEnabled && state.count("checkin_try") == 0 && state.count("checkin") == 0) {
            val r = PetResult.write { apis.care.claimCheckinFood() }
            state = state.bump("checkin_try")
            when {
                r is PetResult.Ok && r.value != null -> {
                    state = state.bump("checkin")
                    actions += "签到领食物（库存 ${r.value}）"
                }
                r is PetResult.Ok -> actions += "签到已领过"
                r is PetResult.Rejected -> actions += "签到被拒 ${r.describe()}"
                else -> actions += "签到${r.describe()}"
            }
        }

        // 对齐 SideTasks.mail：每 6 小时重试一次，不因领过或 136610 锁死全天；非 136610 的 ≥100000 业务拒码挂提醒
        if (cfg.mailEnabled && (state.lastMailCheckAtMs <= 0L || nowMs - state.lastMailCheckAtMs >= PetRunnerEnv.MAIL_CHECK_INTERVAL_MS)) {
            val r = PetResult.write { apis.mail.batchClaim() }
            state = state.copy(lastMailCheckAtMs = nowMs)
            when {
                r.ok -> {
                    state = state.bump("mail_claim").clearAlert("mail")
                    actions += "信箱一键领取"
                }
                r is PetResult.Rejected && r.code == PetProto.CODE_MAIL_NOTHING -> {
                    state = state.clearAlert("mail")
                    actions += "信箱暂无可领（136610）"
                }
                r is PetResult.Rejected && r.code >= 100_000 -> {
                    state = state.withAlert(
                        id = "mail",
                        text = "信箱里有奖励未能自动领取（服务器返回 ${r.code}），请到 QQ 宠物信箱手动领取。",
                        nowMs = nowMs,
                        level = "info",
                    )
                    actions += "信箱一键领取被拒（${r.code}），已挂手动领取提醒"
                }
                else -> actions += "信箱领取未确认：${r.describe()}"
            }
        }

        if (cfg.dailyItemEnabled && state.count("daily_item_try") == 0 && state.count("daily_item") == 0) {
            val r = PetResult.write { apis.item.claimDaily() }
            state = state.bump("daily_item_try")
            if (r.ok) {
                state = state.bump("daily_item")
                actions += "领取每日免费学习道具"
            }
        }

        if (cfg.diaryLikeEnabled && state.count("diary_like_try") == 0) {
            state = state.bump("diary_like_try")
            val month = Instant.ofEpochMilli(nowMs).atZone(env.zone).toLocalDate().format(DateTimeFormatter.ofPattern("yyyy-MM"))
            val entries = PetResult.read { apis.diary.month(month) }.getOrNull()
            if (entries == null) {
                actions += "日记列表读取失败，明天再试"
            } else if (entries.isEmpty()) {
                actions += "本月还没有日记"
            } else {
                var liked = 0
                for (entry in entries.takeLast(cfg.diaryLikeTailDays.coerceIn(1, 7))) {
                    val w = PetResult.write { apis.diary.like(entry.uuid) }
                    if (w.ok && w.getOrNull()?.isNotEmpty() == true) liked++
                    env.jitter()
                }
                if (liked > 0) actions += "日记点赞 $liked 篇"
            }
        }

        if (cfg.vipGiftEnabled && state.count("svip_try") == 0 && state.count("vip_gift") == 0) {
            state = state.bump("svip_try")
            val giftRes = PetResult.read { apis.vip.receiveInfo() }
            val gift = giftRes.getOrNull()
            if (gift?.claimable == true) {
                val r = PetResult.write { apis.vip.claim(gift.subActId) }
                if (r.ok) {
                    val json = r.getOrNull().orEmpty()
                    val code = runCatching { JSONObject(json).optInt("Code", Int.MIN_VALUE) }.getOrDefault(Int.MIN_VALUE)
                    when (code) {
                        0 -> {
                            state = state.bump("vip_gift")
                            actions += "领取 VIP 礼包 ${json.take(80)}"
                        }
                        -4020 -> {
                            state = state.bump("vip_gift")
                            actions += "VIP 礼包今天已经领过（-4020）"
                        }
                        else -> actions += "VIP 礼包领取未确认（${json.ifBlank { "空回包" }.take(80)}）"
                    }
                } else {
                    actions += "VIP 礼包领取失败：${r.describe()}"
                }
            } else if (gift != null) {
                actions += "VIP 礼包今日无可领（state=${gift.state}）"
            } else {
                actions += "VIP 礼包状态读取失败（${giftRes.describe()}），明天再试"
            }
        }

        if (cfg.adGiftOn && state.count("ad_gift_try") == 0 && state.count("ad_gift") == 0) {
            val petId = runCatching { apis.ensurePetId() }.getOrDefault(state.petId)
            if (petId.isNotEmpty()) {
                state = state.bump("ad_gift_try")
                val r = apis.rewardAd.watchDailyGift(petId)
                if (r.ok) {
                    state = state.bump("ad_gift")
                    actions += "看广告领福利"
                } else {
                    env.log(PetRunnerEnv.TAG, "uin=${apis.session.uin} 每日广告福利未领取：${r.message}")
                }
            }
        }
        val coinBagDue = cfg.coinBagEnabled && !state.coinBagBlockedToday &&
            (state.lastCoinBagScanAtMs <= 0L ||
                nowMs - state.lastCoinBagScanAtMs >= cfg.coinBagEveryMin.coerceAtLeast(1) * 60_000L)
        if (coinBagDue) {
            state = state.copy(lastCoinBagScanAtMs = nowMs)
            val maxBags = if (cfg.coinBagMaxPerDay < 0) Int.MAX_VALUE else cfg.coinBagMaxPerDay
            val remainingBags = (maxBags - state.count("coin_bag")).coerceAtLeast(0)
            val ownIds = if (remainingBags <= 0) emptyList() else PetResult.read { apis.friend.ownCoinBagIds() }.getOrNull()
            if (remainingBags > 0 && ownIds == null) {
                actions += "金币袋查询失败，稍后重试"
            } else if (remainingBags > 0 && ownIds != null) {
                val selfPetId = state.petId.ifEmpty {
                    apis.session.petId.ifEmpty { runCatching { apis.ensurePetId() }.getOrDefault("") }
                }
                if (selfPetId.isNotEmpty() && state.petId.isEmpty()) {
                    state = state.copy(petId = selfPetId)
                }
                val pool = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
                val friendBags = pool
                    .filter {
                        it.uin != apis.selfUin() && it.bagId.isNotEmpty() &&
                            it.uin !in state.pkExcludedUins &&
                            FriendLists.allows(it.uin, cfg.friendList, cfg.friendListMode)
                    }
                    .associateBy { it.bagId }
                val perRoundBudget = minOf(remainingBags, cfg.sparkPerRound.coerceAtLeast(1))
                var opened = 0
                var ownOpened = 0
                var friendOpened = 0
                var rejectStreak = 0
                var goldRef: Long? = null
                var goldGained = 0L
                fun claim(ownerPetId: String, bagId: String): Boolean {
                    if (state.coinBagBlockedToday || opened >= perRoundBudget || bagId in state.claimedCoinBags) return false
                    // 对齐 FriendManager.coinBagRound：先查 0x9d71 详情，再 0x9d70 领取，按领前后余额差计 coinbag_gold
                    PetResult.read { apis.friend.coinBagInfo(bagId) }
                    env.sleepQuietly(env.random.nextLong(500L, 1_000L))
                    if (goldRef == null) {
                        goldRef = PetResult.read { apis.profile.values(withGold = true).gold.toLong() }.getOrNull()
                    }
                    val r = PetResult.write { apis.friend.openCoinBag(ownerPetId, bagId) }
                    env.sleepQuietly(env.random.nextLong(600L, 1_000L))
                    val afterGold = PetResult.read { apis.profile.values(withGold = true).gold.toLong() }.getOrNull()
                    val beforeGold = goldRef
                    if (beforeGold != null && afterGold != null) {
                        goldGained += (afterGold - beforeGold).coerceAtLeast(0L)
                        goldRef = afterGold
                    }
                    state = state.copy(
                        claimedCoinBags = (state.claimedCoinBags + bagId).takeLast(PetAccountState.MAX_CLAIMED_BAGS),
                    )
                    if (!r.ok) {
                        if (r is PetResult.Rejected) {
                            rejectStreak++
                            val limitHit = r.message.contains("上限") || r.message.contains("频繁") || r.message.contains("明日")
                            if (limitHit || rejectStreak >= 3) {
                                state = state.copy(coinBagBlockedToday = true)
                                actions += "金币袋触发今日上限/限流（${r.describe()}），本日停止扫描"
                            }
                        }
                        return false
                    }
                    rejectStreak = 0
                    opened++
                    env.sleepQuietly(env.random.nextLong(1_500L, 4_000L))
                    return true
                }
                if (selfPetId.isNotEmpty()) {
                    for (bag in ownIds.filter { it !in friendBags }) {
                        if (state.coinBagBlockedToday || opened >= perRoundBudget) break
                        if (claim(selfPetId, bag)) ownOpened++
                    }
                }
                for ((bag, friend) in friendBags) {
                    if (state.coinBagBlockedToday || opened >= perRoundBudget) break
                    if (claim(friend.petId, bag)) friendOpened++
                }
                if (opened > 0) {
                    state = state.copy(
                        counters = state.counters + mapOf(
                            "coin_bag" to (state.count("coin_bag") + opened),
                            "coinbag_gold" to (state.count("coinbag_gold") + goldGained.toInt()),
                        ),
                    )
                    actions += "领取金币袋 $opened 个（自己 $ownOpened / 好友 $friendOpened，到手 $goldGained 金币）"
                }
            }
        }

        return state
    }

    fun coinBagNextAtMs(cfg: PetPolicyConfig, state: PetAccountState): Long? {
        if (!cfg.coinBagEnabled || state.coinBagBlockedToday) return null
        if (cfg.coinBagMaxPerDay >= 0 && state.count("coin_bag") >= cfg.coinBagMaxPerDay) return null
        if (state.lastCoinBagScanAtMs <= 0L) return null
        return state.lastCoinBagScanAtMs + cfg.coinBagEveryMin.coerceIn(1, 60) * 60_000L
    }

    fun runCare(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState = runCareWithRetry(apis, cfg, stateIn, nowMs, actions).first

    /** 按需单次照料（求解器因单趟消耗高于当前值而要求先补给时使用，不受阈值地板限制）。 */
    fun careOnce(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        careKind: String,
        nowMs: Long,
        actions: MutableList<String>,
    ): Pair<PetAccountState, Boolean> {
        if (!cfg.careEnabled) return stateIn to false
        var state = stateIn
        var values = state.values
        return when (careKind) {
            "feed" -> {
                if (PetGuards.careBlocked(state, PetGuards.KEY_FEED, nowMs)) {
                    actions += "喂食被冷却/连拒拦下，跳过"
                    return state to false
                }
                val stock = ensureFoodStock(apis, cfg, state, values, actions)
                state = state.noteSpend(stock.spent)
                if (!stock.ok) return state to true
                val before = values.hunger
                val r = PetResult.write { apis.care.feed() }
                env.pace(cfg)
                val after = PetResult.read { apis.profile.values(withGold = false) }.getOrNull()
                if (after != null && after.hunger > before) {
                    state = PetGuards.clearCareFailure(state.bump("feed"), PetGuards.KEY_FEED)
                    values = values.copy(hunger = after.hunger, feel = after.feel, clean = after.clean)
                    actions += "喂食 ${before.toInt()}→${after.hunger.toInt()}"
                    state.copy(values = values, valuesAtMs = nowMs)
                        .addEvent(PetTimelineEvent(atMs = nowMs, kind = "care", name = "照顾", note = "喂食 1 次")) to false
                } else {
                    val (ns, msg) = PetGuards.noteCareFailure(state, PetGuards.KEY_FEED, r.describe(), nowMs)
                    actions += "喂食未生效：$msg"
                    ns.copy(values = values, valuesAtMs = nowMs) to true
                }
            }
            "bath" -> {
                if (PetGuards.careBlocked(state, PetGuards.KEY_BATH, nowMs)) {
                    actions += "洗澡被冷却/连拒拦下，跳过"
                    return state to false
                }
                val stock = ensureSoapStock(apis, cfg, state, values, actions)
                state = state.noteSpend(stock.spent)
                if (!stock.ok) return state to true
                val before = values.clean
                val r = PetResult.write { apis.care.bathRaw() }
                val replied = r.getOrNull()?.let { PetParsers.bathClean(it)?.toDouble() }
                val after = replied ?: PetResult.read { apis.profile.values(withGold = false) }.getOrNull()?.clean ?: before
                env.pace(cfg)
                if (after > before) {
                    state = PetGuards.clearCareFailure(state.bump("bath"), PetGuards.KEY_BATH)
                    values = values.copy(clean = after)
                    actions += "洗澡 ${before.toInt()}→${after.toInt()}"
                    state.copy(values = values, valuesAtMs = nowMs)
                        .addEvent(PetTimelineEvent(atMs = nowMs, kind = "care", name = "照顾", note = "洗澡 1 次")) to false
                } else {
                    val (ns, msg) = PetGuards.noteCareFailure(state, PetGuards.KEY_BATH, r.describe(), nowMs)
                    actions += "洗澡未生效：$msg"
                    ns.copy(values = values, valuesAtMs = nowMs) to true
                }
            }
            else -> runCareWithRetry(apis, cfg, stateIn, nowMs, actions)
        }
    }

    /** @return (新状态, 是否因喂/洗未生效需要 30 秒后重试并中止本轮派活) */
    fun runCareWithRetry(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): Pair<PetAccountState, Boolean> {
        if (!cfg.careEnabled) return stateIn to false
        var state = stateIn
        var values = state.values
        var guard = 0
        var fed = 0
        var bathed = 0
        var needRetry30s = false

        val feedUntil = if (cfg.feedFull) 100 else cfg.feedThreshold
        while (values.hunger < feedUntil && guard < cfg.maxCareActionsPerCycle) {
            if (PetGuards.careBlocked(state, PetGuards.KEY_FEED, nowMs)) {
                if (guard == 0) actions += "喂食被冷却/连拒拦下，跳过"
                break
            }
            guard++
            val foodStock = ensureFoodStock(apis, cfg, state, values, actions)
            state = state.noteSpend(foodStock.spent)
            if (!foodStock.ok) break
            val before = values.hunger
            val r = PetResult.write { apis.care.feed() }
            env.pace(cfg)
            val after = PetResult.read { apis.profile.values(withGold = false) }.getOrNull()
            if (after != null && after.hunger > before) {
                state = PetGuards.clearCareFailure(state.bump("feed"), PetGuards.KEY_FEED)
                values = values.copy(hunger = after.hunger, feel = after.feel, clean = after.clean)
                fed++
                actions += "喂食 ${before.toInt()}→${after.hunger.toInt()}"
            } else {
                val (ns, msg) = PetGuards.noteCareFailure(state, PetGuards.KEY_FEED, r.describe(), nowMs)
                state = ns
                actions += "喂食未生效：$msg"
                needRetry30s = true
                break
            }
            if (values.hunger >= feedUntil) break
        }

        guard = 0
        while (values.clean < cfg.cleanThreshold && guard < cfg.maxCareActionsPerCycle) {
            if (PetGuards.careBlocked(state, PetGuards.KEY_BATH, nowMs)) {
                if (guard == 0) actions += "洗澡被冷却/连拒拦下，跳过"
                break
            }
            guard++
            val soapStock = ensureSoapStock(apis, cfg, state, values, actions)
            state = state.noteSpend(soapStock.spent)
            if (!soapStock.ok) break
            val before = values.clean
            val r = PetResult.write { apis.care.bathRaw() }
            val replied = r.getOrNull()?.let { PetParsers.bathClean(it)?.toDouble() }
            val after = replied ?: PetResult.read { apis.profile.values(withGold = false) }.getOrNull()?.clean ?: before
            env.pace(cfg)
            if (after > before) {
                state = PetGuards.clearCareFailure(state.bump("bath"), PetGuards.KEY_BATH)
                values = values.copy(clean = after)
                bathed++
                actions += "洗澡 ${before.toInt()}→${after.toInt()}"
            } else {
                val (ns, msg) = PetGuards.noteCareFailure(state, PetGuards.KEY_BATH, r.describe(), nowMs)
                state = ns
                actions += "洗澡未生效：$msg"
                needRetry30s = true
                break
            }
            if (values.clean >= cfg.cleanThreshold) break
        }

        state = state.copy(values = values, valuesAtMs = nowMs)
        if (fed > 0 || bathed > 0) {
            state = state.addEvent(
                PetTimelineEvent(
                    atMs = nowMs,
                    kind = "care",
                    name = "照顾",
                    note = listOfNotNull(
                        if (fed > 0) "喂食 $fed 次" else null,
                        if (bathed > 0) "洗澡 $bathed 次" else null,
                    ).joinToString(" · "),
                ),
            )
        }
        return state to needRetry30s
    }

    private data class StockResult(val ok: Boolean, val spent: Long = 0L)

    private fun ensureFoodStock(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        values: PetValuesSnapshot,
        actions: MutableList<String>,
    ): StockResult {
        val stock = PetResult.read { apis.care.biscuits() }.getOrNull()
        if (stock == null) {
            actions += "饼干库存读取失败，暂不补货"
            return StockResult(false)
        }
        if (stock > 0L) return StockResult(true)
        if (!cfg.autoBuyFood) {
            actions += "饼干缺货且自动购买关闭"
            return StockResult(false)
        }
        val cost = cfg.foodRestock.toLong() * cfg.biscuitPrice
        if (state.moduleSpendGold + cost > cfg.dailySpendCapGold) {
            actions += "饼干补货超出当日支出上限（需 $cost）"
            return StockResult(false)
        }
        if (values.gold > 0L && values.gold - cost < cfg.reserveGold) {
            actions += "饼干补货后将低于预留金币（需 $cost，当前 ${values.gold}，预留 ${cfg.reserveGold}）"
            return StockResult(false)
        }
        val buy = PetResult.write { apis.care.buyFood(cfg.foodRestock) }
        if (!buy.ok) {
            actions += "买饼干失败：${buy.describe()}"
            return StockResult(false)
        }
        val paid = buy.getOrNull()?.let { Regex("""cost=(\d+)""").find(it)?.groupValues?.get(1)?.toLongOrNull() } ?: cost
        actions += "自动补货饼干 ${cfg.foodRestock} 个（花费 $paid）"
        return StockResult(PetResult.read { apis.care.biscuits() }.getOrNull().orZero() > 0, paid)
    }

    private fun ensureSoapStock(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        values: PetValuesSnapshot,
        actions: MutableList<String>,
    ): StockResult {
        val soap = PetResult.read { apis.care.soap() }.getOrNull()
        if (soap == null) {
            actions += "香皂库存读取失败，暂不补货"
            return StockResult(false)
        }
        if (soap > 0L) return StockResult(true)
        if (!cfg.autoBuyBath) {
            actions += "香皂缺货且自动购买关闭"
            return StockResult(false)
        }
        val cost = cfg.bathRestock.toLong() * cfg.soapPrice
        if (state.moduleSpendGold + cost > cfg.dailySpendCapGold) {
            actions += "香皂补货超出当日支出上限（需 $cost）"
            return StockResult(false)
        }
        if (values.gold > 0L && values.gold - cost < cfg.reserveGold) {
            actions += "香皂补货后将低于预留金币（需 $cost，当前 ${values.gold}，预留 ${cfg.reserveGold}）"
            return StockResult(false)
        }
        val buy = PetResult.write { apis.care.buyBathItem(PetProto.SOAP_ITEM_ID, cfg.bathRestock) }
        val code = buy.getOrNull()?.let { Regex("""result=(\d+)""").find(it)?.groupValues?.get(1)?.toLongOrNull() }
        if (code != 1L) {
            actions += "买香皂失败：${buy.describe()}"
            return StockResult(false)
        }
        actions += "自动补货香皂 ${cfg.bathRestock} 个（花费 $cost）"
        return StockResult(PetResult.read { apis.care.soap() }.getOrNull().orZero() > 0, cost)
    }
}
