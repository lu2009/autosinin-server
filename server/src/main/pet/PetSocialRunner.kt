package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.PetCaps
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.PetResult
import io.github.luna.autosinin.protocol.pet.SparkStage
import io.github.luna.autosinin.protocol.pet.api.PetApis
import java.time.Instant
import java.time.LocalDate

/** 好友互动、代照顾、火花互踩、PK 与雇佣规划/被雇通知。 */
internal class PetSocialRunner(
    private val env: PetRunnerEnv,
    private val story: PetStoryHandler,
) {

    fun maybePk(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (!cfg.pkEnabled) return stateIn
        val gapWait = env.taskGapWaitMs(cfg, stateIn, nowMs)
        if (gapWait > 0) {
            actions += "任务间隔：${(gapWait + 999) / 1000}s 后再打 PK"
            return stateIn.copy(nextWakeAtMs = nowMs + gapWait)
        }
        if (cfg.pkMaxPerDay >= 0 && !PetCaps.allows(stateIn.count("pk"), cfg.pkMaxPerDay)) return stateIn
        if (env.random.nextInt(100) >= cfg.pkChancePercent.coerceIn(0, 100)) return stateIn
        return executePk(apis, cfg, stateIn, nowMs, actions)
    }

    /** 主任务进行中顺带 PK（对齐 AutoRunner.bypassPk）：不占主任务时间、不受任务间隔阻断。 */
    fun bypassPk(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (!cfg.pkEnabled) return stateIn
        if (cfg.pkMaxPerDay >= 0 && !PetCaps.allows(stateIn.count("pk"), cfg.pkMaxPerDay)) return stateIn
        if (env.random.nextInt(100) >= cfg.pkChancePercent.coerceIn(0, 100)) return stateIn
        return executePk(apis, cfg, stateIn, nowMs, actions, preservePending = true)
    }

    /** 手动触发打一场 PK（对齐 Autoqqpet FriendCommands "pk"）。 */
    fun pkNow(uin: String): Pair<Boolean, String> {
        val apis = env.runtime.apis(uin)
        val cfg = env.store.loadConfig(uin)
        val state = env.store.loadState(uin)
        val nowMs = env.clock()
        val actions = ArrayList<String>()
        val beforeCount = state.count("pk")
        val next = executePk(apis, cfg, state, nowMs, actions)
        if (next != state) env.store.saveState(uin, next)
        val ok = next.count("pk") > beforeCount
        val detail = actions.lastOrNull() ?: if (ok) "PK 完成" else "未开成 PK"
        return ok to detail
    }

    private fun executePk(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
        preservePending: Boolean = false,
    ): PetAccountState {
        var state0 = stateIn
        val ownPower = (state0.strength + state0.intel + state0.charm).takeIf { it > 0 }
            ?: PetResult.read { apis.profile.attributes() }.getOrNull()?.also { a ->
                state0 = state0.copy(strength = a.strength, intel = a.intel, charm = a.charm, attributesAtMs = nowMs)
            }?.power
            ?: PetResult.read { apis.profile.pkPower() }.getOrNull()?.power
            ?: 0L
        val pool = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
        val probeList = pool.filter {
            it.uin != apis.selfUin() && it.petId.isNotEmpty() &&
                FriendLists.allows(it.uin, cfg.friendList, cfg.friendListMode) &&
                it.uin !in state0.pkExcludedUins
        }.take(8)
        if (probeList.isEmpty()) {
            actions += "PK 跳过：无符合名单的候选好友"
            return state0
        }
        val powerCache = state0.friendPowerCache.toMutableMap()
        val cands = probeList.map { f ->
            val p = when {
                f.power > 0L -> f.power
                powerCache[f.petId]?.let { nowMs - it.atMs < 6 * 3600_000L } == true -> powerCache.getValue(f.petId).power
                else -> {
                    val fetched = PetResult.read { apis.profile.attributes(f.petId)?.power ?: 0L }.getOrNull() ?: 0L
                    powerCache[f.petId] = PetCachedPower(fetched, nowMs)
                    fetched
                }
            }
            f to p
        }
        state0 = state0.copy(
            friendPowerCache = powerCache.entries.toList().takeLast(500).associate { it.key to it.value },
        )
        val known = cands.filter { it.second > 0L }
        val qualified = if (ownPower <= 0L || known.isEmpty()) {
            cands
        } else {
            known.filter { it.second * 100L <= ownPower * cfg.pkMarginPct.coerceIn(1, 200) }
        }
        val picked = if (qualified.isEmpty()) null else qualified[env.random.nextInt(qualified.size)]
        if (picked == null) {
            actions += "PK 跳过：看了 ${cands.size} 个好友，没人战力 ≤ 我方 $ownPower 的 ${cfg.pkMarginPct}%"
            return state0
        }
        val (opponent, oppPower) = picked

        val started = PetResult.write { apis.story.startPk(opponent.uin, opponent.petId) }
        val storyId = started.getOrNull()?.storyId.orEmpty()
        if (!storyId.startsWith("6900_")) {
            actions += "PK 未开成（${started.describe()}）"
            return state0.bump("pk-attempt-fail")
        }
        var state = state0.markMine(storyId)
        val (counted, _) = state.countTaskOnce(storyId, "pk", 0)
        state = counted.addEvent(PetTimelineEvent(nowMs, "pk", opponent.displayName, 8))
        actions += "PK 开始：${opponent.displayName}（战力 $oppPower / 我方 $ownPower）"
        env.sleepQuietly(env.random.nextLong(8_500L, 10_500L))
        var r = PetResult.write { apis.story.recall(storyId) }
        if (r is PetResult.Rejected) r = PetResult.write { apis.story.settle(storyId) }
        var outcome = r.getOrNull()
        if (outcome == null || outcome.pkWon == null) {
            outcome = PetResult.read { apis.story.settlementOutcome(storyId, nowMs) }.getOrNull()
        }
        if (outcome == null || (outcome.empty && outcome.pkWon == null)) {
            actions += "PK 结算未确认（${r.describe()}），下一轮再收"
            return if (preservePending) {
                state
            } else {
                state.copy(
                    pending = PetPendingStory(
                        storyId = storyId,
                        kind = "pk",
                        name = opponent.displayName,
                        dispatchedAtMs = nowMs,
                        expectedEndAtMs = nowMs + 15_000L,
                        durationSec = 8,
                    ),
                    nextWakeAtMs = nowMs + 15_000L,
                )
            }
        }
        state = state.markSettled(storyId).let { if (preservePending) it else it.copy(pending = null) }
        if (!outcome.empty) state = story.recordOutcome(state, outcome)
        val record = PetPkRecord(
            uin = opponent.uin,
            name = opponent.displayName,
            won = outcome.pkWon,
            power = oppPower,
            atMs = nowMs,
            title = outcome.title,
            rewards = outcome.rewards.associate { it.name to it.amount },
        )
        state = state.copy(pkHistory = (state.pkHistory + record).takeLast(50))
        when (outcome.pkWon) {
            true -> {
                state = state.bump("pk_win")
                actions += "PK 赢了 ${opponent.displayName}：${story.describeOutcome(outcome)}"
            }
            false -> {
                state = state.bump("pk_loss")
                actions += "PK 输了 ${opponent.displayName}：${story.describeOutcome(outcome)}"
                if (cfg.pkBlacklistOnLoss && opponent.uin !in state.pkExcludedUins) {
                    state = state.copy(pkExcludedUins = (state.pkExcludedUins + opponent.uin).takeLast(500))
                    actions += "已把 ${opponent.displayName} 移出 PK/互动范围（可在诊断里解除）"
                }
            }
            null -> actions += "PK 结果未知：${story.describeOutcome(outcome)}"
        }
        return if (preservePending) state else state.copy(nextWakeAtMs = nowMs + 5_000L)
    }

    fun planHires(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        actions: MutableList<String>,
        targetCareer: Long = 0,
        targetDurationMin: Int = 0,
    ): Pair<PetAccountState, List<PetHireRef>> {
        if (!cfg.autoHireFriend) return state to emptyList()
        if (cfg.hireMaxPerDay >= 0 && state.hiresToday >= cfg.hireMaxPerDay) {
            actions += "今日雇佣开工已达上限（${cfg.hireMaxPerDay}）"
            return state to emptyList()
        }
        var next = state
        val out = ArrayList<PetHireRef>()
        val active = state.activeHire
        if (active != null) {
            val allowedByList = FriendLists.allows(active.uin, cfg.hireList, cfg.hireListMode) &&
                active.uin !in state.pkExcludedUins
            if (!allowedByList) {
                next = next.copy(activeHire = null)
                actions += "已建立的雇佣对象已被名单排除，重新挑人"
            } else {
                val st = PetResult.read { apis.friend.status(active.uin, active.petId) }.getOrNull()
                if (st == null || st.hireable) {
                    out += active
                    actions += "复用雇佣对象 ${active.name.ifBlank { active.uin }}"
                } else {
                    next = next.copy(activeHire = null)
                    actions += "已建立的雇佣对象不可雇（${st.reason}），重新挑人"
                }
            }
        }
        // 对齐 AutoRunner.hirePlan + startWorkWalking：复用对象可用时直接返回，不提前拉全量好友池；
        // 仅在没有复用对象或复用开工被服务器明确拒绝时，才调用 rankFreshHires 懒加载排名队列。
        if (out.isNotEmpty()) return next to out
        val fresh = rankFreshHires(apis, cfg, next, actions, targetCareer, targetDurationMin)
        return next to fresh
    }

    /** 懒加载全量雇佣排名列表（仅在无复用对象或复用被拒时调用，省包）。 */
    fun rankFreshHires(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        actions: MutableList<String>,
        targetCareer: Long = 0,
        targetDurationMin: Int = 0,
        excludeUins: Set<String> = emptySet(),
    ): List<PetHireRef> {
        val rawPool = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
            .filter {
                it.uin != apis.selfUin() && it.petId.isNotEmpty() &&
                    it.uin !in excludeUins &&
                    it.uin !in state.pkExcludedUins
            }
        val pool = rawPool.filter { FriendLists.allows(it.uin, cfg.hireList, cfg.hireListMode) }
        if (cfg.hireList.isNotEmpty() && rawPool.isNotEmpty() && pool.isEmpty()) {
            actions += if (cfg.hireListMode == "bl") {
                "可雇好友均在雇佣黑名单内，本轮不雇"
            } else {
                "雇佣白名单有 ${cfg.hireList.size} 人，但当前都不在可雇好友池里，本轮不雇"
            }
            return emptyList()
        }
        val capTables = HashMap<String, Map<Int, Int>>()
        val ranked = if (targetCareer > 0) {
            pool.map { friend ->
                val parsed = PetResult.read { apis.story.jobs(targetCareer, friend.petId) }.getOrNull()
                    ?.map { PetSceneEconomics.parseJob(it, targetCareer) }.orEmpty()
                val table = parsed.filter { it.hireBonusCap >= 0 }.associate { it.durationMin to it.hireBonusCap }
                if (table.isNotEmpty()) capTables[friend.uin] = table
                val cap = parsed.firstOrNull { targetDurationMin <= 0 || it.durationMin == targetDurationMin }?.hireBonusCap ?: -1
                friend to cap
            }.sortedByDescending { it.second }
        } else {
            pool.take(cfg.hireProbeLimit.coerceAtLeast(5)).map { it to -1 }
        }
        val out = ArrayList<PetHireRef>()
        for ((friend, cap) in ranked) {
            val st = PetResult.read { apis.friend.status(friend.uin, friend.petId) }.getOrNull()
            if (st?.hireable == true) {
                out += PetHireRef(friend.uin, friend.petId, friend.displayName, capTables[friend.uin].orEmpty())
                if (cap >= 0 && out.size <= 3) actions += "雇佣候选 ${friend.displayName} 加成上限 $cap"
            }
        }
        if (out.isEmpty()) actions += "好友池里没有可雇对象"
        return out
    }

    fun maybeFriends(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (!cfg.friendEnabled || cfg.friendMaxPerCycle <= 0) return stateIn
        val interval = if (cfg.friendIntervalMinutes <= 0) Long.MAX_VALUE else cfg.friendIntervalMinutes * 60_000L
        if (stateIn.lastFriendCycleAtMs > 0 && nowMs - stateIn.lastFriendCycleAtMs < interval) return stateIn
        val pool = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
        var state = stateIn.copy(lastFriendCycleAtMs = nowMs)
        if (pool.isEmpty()) {
            actions += "好友池为空，跳过互动"
            return state
        }
        var visited = 0
        var poked = 0
        var patted = 0
        val failCounts = state.friendFailCounts.toMutableMap()
        val autoSkip = state.friendAutoSkipToday.toMutableList()
        for (friend in pool.filter {
            it.uin != apis.selfUin() &&
                FriendLists.allows(it.uin, cfg.friendList, cfg.friendListMode) &&
                it.uin !in stateIn.pkExcludedUins &&
                it.uin !in autoSkip &&
                (!cfg.patSparkOnly || stateIn.sparkRoster.any { s -> s.uin == it.uin })
        }.shuffled(env.random).take(cfg.friendMaxPerCycle)) {
            var friendOk = false
            var friendFailed = false
            if (cfg.friendVisit) {
                val r = PetResult.write { apis.friend.visit(friend.uin, friend.petId) }
                if (r.ok) {
                    visited++
                    friendOk = true
                    state = state.bump("friend_visit")
                } else {
                    friendFailed = true
                }
                env.jitter()
            }
            if (cfg.friendPoke) {
                val r = PetResult.write { apis.friend.poke(friend.uin) }
                when {
                    r.ok -> {
                        poked++
                        friendOk = true
                        state = state.bump("friend_poke")
                    }
                    r is PetResult.Rejected && r.code == PetProto.CODE_POKE_REPEAT -> friendOk = true
                    else -> friendFailed = true
                }
                env.jitter()
            }
            if (friendOk) {
                failCounts.remove(friend.uin)
            } else if (friendFailed) {
                val fails = (failCounts[friend.uin] ?: 0) + 1
                if (fails >= 3) {
                    failCounts.remove(friend.uin)
                    if (friend.uin !in autoSkip) autoSkip += friend.uin
                    actions += "好友 ${friend.displayName} 连续失败 $fails 次，今日自动跳过"
                } else {
                    failCounts[friend.uin] = fails
                }
            }
            // 摸好友已拆出为独立 maybePat()（每 5 分钟、按人每日去重）；福袋统一由 PetCareAndClaims 领取
        }
        state = state.copy(
            friendAutoSkipToday = autoSkip.takeLast(PetAccountState.MAX_FRIEND_AUTO_SKIP),
            friendFailCounts = failCounts,
        )
        if (cfg.likeBackEnabled) {
            val visitors = PetResult.read { apis.friend.likeVisitors() }.getOrNull().orEmpty()
            for (v in visitors.filter {
                it.today && it.uin != apis.selfUin() &&
                    FriendLists.allows(it.uin, cfg.friendList, cfg.friendListMode)
            }.take(3)) {
                PetResult.write { apis.friend.poke(v.uin) }
                env.jitter()
            }
        }
        if (visited + poked + patted > 0) actions += "好友互动：访问$visited 踩踩$poked 摸摸$patted"
        env.store.recordRun(
            uin = apis.session.uin,
            taskKey = "pet_friend",
            ok = true,
            pending = false,
            detail = "访问$visited 踩踩$poked 摸摸$patted（池 ${pool.size}）",
            durationMs = 0,
        )
        return state
    }

    fun maybeFriendCare(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (!cfg.friendCareEnabled && !cfg.friendOneClickEnabled) return stateIn
        if (stateIn.lastFriendCareAtMs > 0 && nowMs - stateIn.lastFriendCareAtMs < PetRunnerEnv.FRIEND_CARE_INTERVAL_MS) return stateIn
        val pool = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
        var state = stateIn.copy(lastFriendCareAtMs = nowMs)
        if (pool.isEmpty()) {
            actions += "好友池为空，跳过代照顾"
            return state
        }
        var cared = 0
        var oneClick = 0
        for (friend in pool.filter {
            it.uin != apis.selfUin() && it.petId.isNotEmpty() &&
                FriendLists.allows(it.uin, cfg.friendList, cfg.friendListMode) &&
                it.uin !in stateIn.pkExcludedUins
        }.shuffled(env.random).take(cfg.friendMaxPerCycle.coerceIn(1, 6))) {
            if (cfg.friendOneClickEnabled && cfg.friendOneClickMaxPerDay >= 0 &&
                !PetCaps.allows(state.count("friend_oneclick"), cfg.friendOneClickMaxPerDay)
            ) {
                break
            }
            if (!cfg.friendOneClickEnabled && cfg.friendCareMaxPerDay >= 0 &&
                !PetCaps.allows(state.count("friend_care"), cfg.friendCareMaxPerDay)
            ) {
                break
            }
            val values = PetResult.read { apis.profile.friendValues(friend.petId) }.getOrNull() ?: continue
            val needFeed = values.hunger < cfg.friendCareFloor
            val needBath = values.clean < cfg.friendCareFloor
            if (!needFeed && !needBath) continue
            // 对齐 SideTasks.kt L107：同时开启时优先逐项代照顾，仅单独开启一键照顾时才走 oneClick
            val useOneClick = cfg.friendOneClickEnabled && !cfg.friendCareEnabled
            if (useOneClick) {
                val r = PetResult.write { apis.friend.oneClickCare(friend.petId) }
                env.sleepQuietly(env.random.nextLong(800L, 1_500L))
                val after = PetResult.read { apis.profile.friendValues(friend.petId) }.getOrNull()
                val ok = r.getOrNull() == true || (after != null && (after.hunger > values.hunger || after.clean > values.clean))
                if (ok) {
                    state = state.bump("friend_oneclick")
                    oneClick++
                }
                continue
            }
            if (needFeed) {
                val stock = PetResult.read { apis.care.biscuits() }.getOrNull() ?: 0L
                if (stock > 0) {
                    PetResult.write { apis.care.feedFriend(friend.uin, friend.petId) }
                    env.sleepQuietly(env.random.nextLong(700L, 1_200L))
                    val after = PetResult.read { apis.profile.friendValues(friend.petId) }.getOrNull()
                    if (after != null && after.hunger > values.hunger) {
                        state = state.bump("friend_care")
                        cared++
                        if (cfg.feedPushEnabled) {
                            PetResult.write { apis.care.feedPush(friend.uin) }
                        }
                    }
                }
            }
            if (needBath) {
                val soap = PetResult.read { apis.care.soap() }.getOrNull() ?: 0L
                if (soap > 0) {
                    PetResult.write { apis.care.bath(PetProto.SOAP_ITEM_ID, 1, friend.uin, friend.petId) }
                    env.sleepQuietly(env.random.nextLong(700L, 1_200L))
                    val after = PetResult.read { apis.profile.friendValues(friend.petId) }.getOrNull()
                    if (after != null && after.clean > values.clean) {
                        state = state.bump("friend_care")
                        cared++
                    }
                }
            }
        }
        if (cared + oneClick > 0) {
            actions += "好友代照顾：代喂/代洗 $cared 次 · 一键 $oneClick 次"
            env.store.recordRun(
                uin = apis.session.uin,
                taskKey = "pet_friend_care",
                ok = true,
                pending = false,
                detail = "代喂/代洗 $cared 次，一键 $oneClick 次",
                durationMs = 0,
            )
        }
        return state
    }

    fun friendRosterNow(uin: String, forceRefresh: Boolean = false): List<PetFriendRef> {
        val state = env.store.loadState(uin)
        val fresh = state.friendRoster.isNotEmpty() &&
            state.friendRosterAtMs > 0 && env.clock() - state.friendRosterAtMs < PetRunnerEnv.FRIEND_ROSTER_TTL_MS
        if (!forceRefresh && fresh) return enrichFriends(state.friendRoster, state.friendMeta)
        val apis = env.runtime.apis(uin)
        val live = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
            .map { PetFriendRef(it.uin, it.displayName, it.petId) }
            .filter { it.uin.isNotBlank() }
        if (live.isNotEmpty()) {
            val next = state.withFriendRoster(live, env.clock())
            env.store.saveState(uin, next)
            return enrichFriends(live, next.friendMeta)
        }
        return enrichFriends(state.friendRoster, state.friendMeta)
    }

    private fun enrichFriends(items: List<PetFriendRef>, meta: Map<String, PetFriendMeta>): List<PetFriendRef> =
        items.map {
            val m = meta[it.uin]
            if (m == null) it else it.copy(remark = m.remark, group = m.group)
        }

    fun refreshFriendRosterIfDue(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (cfg.friendRosterRefreshMinutes <= 0) return state
        if (state.friendRosterAtMs > 0 && nowMs - state.friendRosterAtMs < cfg.friendRosterRefreshMinutes * 60_000L) return state
        val live = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
            .map { PetFriendRef(it.uin, it.displayName, it.petId) }
            .filter { it.uin.isNotBlank() }
        if (live.isEmpty()) return state
        actions += "好友池缓存更新 ${live.size} 人"
        return state.withFriendRoster(live, nowMs)
    }

    fun pokeSparkBatchNow(uin: String, targets: List<String>): Int {
        val apis = env.runtime.apis(uin)
        var state = env.store.loadState(uin)
        var okCount = 0
        val today = runCatching { LocalDate.parse(state.day).toEpochDay().toInt() }.getOrDefault(0)
        for (target in targets.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(500)) {
            val r = PetResult.write { apis.friend.poke(target) }
            if (r.ok || (r is PetResult.Rejected && r.code == PetProto.CODE_POKE_REPEAT)) {
                state = markSparkPoked(state, target, today)
                okCount++
            }
        }
        env.store.saveState(uin, state)
        return okCount
    }

    fun pokeSparkNow(uin: String, target: String): Boolean {
        if (target.isBlank()) return false
        val apis = env.runtime.apis(uin)
        val r = PetResult.write { apis.friend.poke(target) }
        val ok = r.ok || (r is PetResult.Rejected && r.code == PetProto.CODE_POKE_REPEAT)
        if (ok) {
            val state = env.store.loadState(uin)
            env.store.saveState(
                uin,
                state.copy(
                    sparkRoster = state.sparkRoster.map {
                        if (it.uin == target) it.copy(pokedToday = true) else it
                    },
                ).bump("spark"),
            )
        }
        return ok
    }

    /** 独立摸好友（1:1 移植自 FriendManager.patRound）：每 5 分钟、按人每日去重、走火花名单。 */
    fun maybePat(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (!cfg.friendPat) return stateIn
        if (stateIn.lastPatAtMs > 0L && nowMs - stateIn.lastPatAtMs < PetRunnerEnv.PAT_INTERVAL_MS) return stateIn
        var state = stateIn.copy(lastPatAtMs = nowMs)
        val self = apis.selfUin()
        val done = state.patToday.toSet()
        val bl = cfg.sparkBlacklist.toSet()
        val pool = if (state.friendRoster.isNotEmpty() && nowMs - state.friendRosterAtMs < PetRunnerEnv.FRIEND_ROSTER_TTL_MS) {
            state.friendRoster.map { it.uin to (it.petId to it.nick) }
        } else {
            val live = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
            if (live.isNotEmpty()) {
                state = state.withFriendRoster(live.map { PetFriendRef(it.uin, it.displayName, it.petId) }, nowMs)
            }
            live.map { it.uin to (it.petId to it.displayName) }
        }
        val sparkUins = state.sparkRoster.map { it.uin }.toSet()
        val targets = pool.filter { (uin, pair) ->
            uin.isNotBlank() && pair.first.isNotBlank() && uin != self && uin !in done &&
                SparkPolicy.allows(uin, bl, cfg.sparkListMode) &&
                (!cfg.patSparkOnly || uin in sparkUins)
        }
        if (targets.isEmpty()) return state
        var patted = 0
        for ((uin, pair) in targets.take(cfg.sparkPerRound.coerceAtLeast(1))) {
            env.sleepQuietly(env.random.nextLong(1_500L, 4_000L))
            val r = PetResult.write { apis.friend.pat(uin, pair.first, nowMs) }
            if (r.ok) {
                state = state.bump("friend_pat").copy(
                    patToday = (state.patToday + uin).distinct().takeLast(2000),
                )
                patted++
            }
        }
        if (patted > 0) actions += "摸好友 $patted 人"
        return state
    }

    fun maybeSpark(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (!cfg.sparkEnabled && !cfg.sparkReturnEnabled && !cfg.sparkRemindOn && !cfg.sparkTonightOn) return stateIn
        var state = stateIn
        val bl = cfg.sparkBlacklist.toSet()

        // 1) 火花列表 3 小时节流刷新（对齐 SideTasks SPARK_LIST_EVERY_MS）
        var sparksLoaded = state.sparkRoster.map {
            io.github.luna.autosinin.protocol.pet.SparkEntry(
                uin = it.uin,
                nick = it.nick,
                petId = state.friendRoster.firstOrNull { f -> f.uin == it.uin }?.petId.orEmpty(),
                stage = runCatching { SparkStage.valueOf(it.stage) }.getOrDefault(SparkStage.UNKNOWN),
                days = it.days,
                gapDays = it.gapDays,
                pokedToday = it.pokedToday,
                text = it.text,
            )
        }
        if (state.lastSparkListAtMs <= 0L || nowMs - state.lastSparkListAtMs >= PetRunnerEnv.SPARK_LIST_INTERVAL_MS) {
            state = state.copy(lastSparkListAtMs = nowMs)
            val fresh = PetResult.read { apis.friend.sparks() }.getOrNull()
            if (fresh != null && fresh.isNotEmpty()) {
                sparksLoaded = fresh
                state = state.copy(
                    sparkRoster = fresh.map {
                        PetSparkSnapshot(it.uin, it.nick, it.stage.name, it.days, it.gapDays, it.pokedToday, it.text, nowMs)
                    },
                    sparkRosterAtMs = nowMs,
                )
                state = state.withSparkFriendHistory(
                    day = state.day,
                    rows = fresh.map {
                        PetSparkFriendHistory(
                            day = state.day, uin = it.uin, nick = it.nick, stage = it.stage.name,
                            days = it.days, gapDays = it.gapDays, pokedToday = it.pokedToday,
                            atRisk = it.stage == SparkStage.REKINDLE && (it.gapDays < 0 || it.gapDays >= SparkPolicy.REMIND_GAP),
                        )
                    },
                )
                val atRisk = SparkPolicy.atRisk(fresh, bl, cfg.sparkListMode)
                state = if (cfg.sparkRemindOn && atRisk.isNotEmpty()) {
                    state.withAlert(
                        id = "spark",
                        text = "火花快清零了：${atRisk.take(3).joinToString("、") { "${it.nick.ifBlank { it.uin }}（${it.days}天）" }}",
                        nowMs = nowMs,
                        level = "info",
                    )
                } else state.clearAlert("spark")
            }
        }

        // 2) 火花踩踩 & 回踩：5 分钟一轮 + 传输失败 5→10→20→40→60min 独立退避（对齐 FriendManager.sparkRound）
        if ((cfg.sparkEnabled || cfg.sparkReturnEnabled) &&
            (state.lastSparkAtMs <= 0L || nowMs - state.lastSparkAtMs >= PetRunnerEnv.SPARK_INTERVAL_MS) &&
            state.sparkBackoffUntilMs <= nowMs
        ) {
            state = state.copy(lastSparkAtMs = nowMs)
            val roster = if (state.friendRoster.isNotEmpty() && nowMs - state.friendRosterAtMs < PetRunnerEnv.FRIEND_ROSTER_TTL_MS) {
                state.friendRoster.map { it.uin }
            } else {
                val live = PetResult.read { apis.friend.pool(maxPages = 150) }.getOrNull().orEmpty()
                if (live.isNotEmpty()) {
                    state = state.withFriendRoster(live.map { PetFriendRef(it.uin, it.displayName, it.petId) }, nowMs)
                    live.map { it.uin }
                } else {
                    sparksLoaded.map { it.uin }
                }
            }.filter { it.isNotBlank() }

            val pokedSet = (state.sparkPokedToday + sparksLoaded.filter { it.pokedToday }.map { it.uin }).toSet()
            val today = runCatching { LocalDate.parse(state.day).toEpochDay().toInt() }.getOrDefault(0)
            val perRound = cfg.sparkPerRound.coerceAtLeast(1)

            val targets = if (cfg.sparkEnabled) {
                SparkPolicy.dailyTargets(
                    roster = roster, blacklist = bl, pokedToday = pokedSet, selfUin = apis.selfUin(),
                    sparks = sparksLoaded, skipToday = state.sparkSkipToday.toSet(),
                    lastPokedDay = state.sparkLastPokedDay, mode = cfg.sparkListMode,
                )
            } else emptyList()

            val visitors = if (cfg.sparkReturnEnabled && targets.size < perRound) {
                PetResult.read { apis.friend.likeVisitors() }.getOrNull().orEmpty()
            } else emptyList()
            val returns = SparkPolicy.returnTargets(
                enabled = cfg.sparkReturnEnabled,
                visitors = visitors,
                roster = roster.toSet(),
                blacklist = bl,
                pokedToday = (pokedSet + targets + state.sparkSkipToday).toSet(),
                selfUin = apis.selfUin(),
                dailyOn = cfg.sparkEnabled,
                mode = cfg.sparkListMode,
            )
            val plan = (targets.map { it to true } + returns.map { it to false }).take(perRound)
            var poked = 0
            for ((uin, updateRoster) in plan) {
                if (cfg.sparkMaxPerDay >= 0 && !PetCaps.allows(state.count("spark"), cfg.sparkMaxPerDay)) break
                env.sleepQuietly(env.random.nextLong(1_500L, 4_000L))
                val r = PetResult.write { apis.friend.poke(uin) }
                val repeat = r is PetResult.Rejected && r.code == PetProto.CODE_POKE_REPEAT
                when {
                    r.ok || repeat -> {
                        state = markSparkPoked(state, uin, today, updateRoster = updateRoster)
                            .bump(if (updateRoster) "spark_poke" else "spark_return")
                        poked++
                    }
                    r is PetResult.Rejected -> {
                        state = state.copy(sparkSkipToday = (state.sparkSkipToday + uin).distinct().takeLast(1000))
                    }
                    else -> {
                        val fails = state.sparkBackoffFails + 1
                        val waitMin = (5L shl (fails - 1).coerceIn(0, 4)).coerceAtMost(60L)
                        state = state.copy(sparkBackoffFails = fails, sparkBackoffUntilMs = nowMs + waitMin * 60_000L)
                        actions += "火花踩踩未确认，本轮停下并退避 $waitMin 分钟"
                        break
                    }
                }
            }
            if (poked > 0) {
                state = state.copy(sparkBackoffFails = 0, sparkBackoffUntilMs = 0L)
                actions += "火花互踩 $poked 人"
            }
        }

        // 3) 今晚断火提醒（1:1 对齐 SparkTonight：每 30 分钟复查、分列双向未踩、一天只响一次后续静默更新）
        if (!cfg.sparkTonightOn) {
            if (state.sparkTonightKey.isNotEmpty()) {
                state = state.clearAlert("spark_tonight").copy(sparkTonightKey = "")
            }
        } else {
            val nowTime = Instant.ofEpochMilli(nowMs).atZone(env.zone).toLocalTime()
            val dueTime = nowTime.hour * 60 + nowTime.minute >= cfg.sparkTonightAtMin.coerceIn(0, 1439)
            if (!dueTime) {
                if (state.sparkTonightKey.isNotEmpty()) {
                    state = state.clearAlert("spark_tonight").copy(sparkTonightKey = "")
                }
            } else if (state.lastSparkTonightAtMs <= 0L || nowMs - state.lastSparkTonightAtMs >= PetRunnerEnv.SPARK_TONIGHT_INTERVAL_MS) {
                state = state.copy(lastSparkTonightAtMs = nowMs, sparkTonightChecked = true)
                val freshSparks = PetResult.read { apis.friend.sparks() }.getOrNull()
                val visitors = PetResult.read { apis.friend.likeVisitors() }.getOrNull()
                if (freshSparks == null || visitors == null) {
                    if (!state.sparkTonightNoDataLogged) {
                        state = state.copy(sparkTonightNoDataLogged = true)
                        actions += "今晚火花：数据读取失败，本次不提醒"
                    }
                } else {
                    val visitedMe = visitors.filter { it.today }.map { it.uin }.toSet()
                    val pokedLocal = state.sparkPokedToday.toSet()
                    val misses = freshSparks.asSequence()
                        .filter { it.stage == SparkStage.LIT && it.uin.isNotEmpty() && it.uin != apis.selfUin() && SparkPolicy.allows(it.uin, bl, cfg.sparkListMode) && !it.pokedToday }
                        .map { Triple(it.uin, it.nick.ifBlank { it.uin }, (it.uin in pokedLocal) to (it.uin in visitedMe)) }
                        .filter { !(it.third.first && it.third.second) }
                        .distinctBy { it.first }
                        .toList()
                    if (misses.isEmpty()) {
                        if (state.sparkTonightKey.isNotEmpty()) {
                            state = state.clearAlert("spark_tonight").copy(sparkTonightKey = "")
                            actions += "今晚火花：均已互踩完成，撤掉提醒"
                        }
                    } else {
                        val key = misses.map { it.first }.sorted().joinToString(",")
                        val theyNot = misses.filter { !it.third.second }.map { it.second }
                        val iNot = misses.filter { !it.third.first }.map { it.second }
                        val parts = buildList {
                            if (theyNot.isNotEmpty()) add("对方还没踩你：${SparkPolicy.names(theyNot)}")
                            if (iNot.isNotEmpty()) add("你还没踩：${SparkPolicy.names(iNot)}")
                        }
                        val text = "今晚 24 点前不互踩，和 ${SparkPolicy.names(misses.map { it.second })} 的火花会熄灭（进入待重燃）。${parts.joinToString("；")}"
                        when {
                            !state.sparkTonightSent -> {
                                state = state.copy(sparkTonightSent = true, sparkTonightKey = key)
                                    .withAlert("spark_tonight", text, nowMs, level = "info", incident = key)
                                actions += text
                            }
                            state.sparkTonightKey == key -> Unit
                            state.sparkTonightKey.isNotEmpty() -> {
                                state = state.copy(sparkTonightKey = key)
                                    .withAlert("spark_tonight", text, nowMs, level = "info", incident = key)
                            }
                        }
                    }
                }
            }
        }
        return state
    }

    private fun markSparkPoked(
        state: PetAccountState,
        uin: String,
        todayEpoch: Int,
        updateRoster: Boolean = true,
    ): PetAccountState = state.bump("spark").copy(
        sparkPokedToday = (state.sparkPokedToday + uin).distinct().takeLast(1000),
        sparkLastPokedDay = (state.sparkLastPokedDay + (uin to todayEpoch)).entries.toList().takeLast(1000)
            .associate { it.key to it.value },
        sparkRoster = if (updateRoster) {
            state.sparkRoster.map { if (it.uin == uin) it.copy(pokedToday = true) else it }
        } else {
            state.sparkRoster
        },
    )

    fun maybePollHiredNotices(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (!cfg.hiredPollEnabled) return stateIn
        if (stateIn.lastNoticePollAtMs > 0 && nowMs - stateIn.lastNoticePollAtMs < PetRunnerEnv.NOTICE_POLL_MS) return stateIn
        var state = stateIn.copy(lastNoticePollAtMs = nowMs)
        val notices = PetResult.read { apis.friend.hiredNotices() }.getOrNull() ?: return state
        val newest = notices.maxByOrNull { it.atMillis } ?: return state
        if (newest.atMillis <= state.lastNoticeAtMs) return state
        state = state.copy(lastNoticeAtMs = newest.atMillis)
        if (cfg.hireAlertOn && nowMs - newest.atMillis <= 6 * 3600_000L) {
            val text = "被 ${newest.employer.ifBlank { "好友" }} 雇佣（${env.clockText(newest.atMillis)}）"
            actions += text
            state = state.withAlert(
                id = "hired",
                text = text,
                nowMs = nowMs,
                incident = newest.atMillis.toString(),
            )
        }
        return state
    }
}
