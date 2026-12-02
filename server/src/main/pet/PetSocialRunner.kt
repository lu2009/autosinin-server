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
    ): PetAccountState {

        val ownPower = (stateIn.strength + stateIn.intel + stateIn.charm).takeIf { it > 0 }
            ?: PetResult.read { apis.profile.pkPower() }.getOrNull()?.power
            ?: 0L
        if (ownPower <= 0) {
            actions += "PK 跳过：读不到我方战力"
            return stateIn
        }
        val pool = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
        val eligible = pool.filter {
            it.uin != apis.selfUin() && it.petId.isNotEmpty() && it.power > 0 &&
                it.uin !in stateIn.pkExcludedUins
        }.filter { it.power * 100L <= ownPower * cfg.pkMarginPct.coerceIn(1, 200) }
        val opponent = if (eligible.isEmpty()) null else eligible[env.random.nextInt(eligible.size)]
        if (opponent == null) {
            actions += "PK 跳过：好友池没有战力 ≤ 我方 ${cfg.pkMarginPct}% 的对手"
            return stateIn
        }

        val started = PetResult.write { apis.story.startPk(opponent.uin, opponent.petId) }
        val storyId = started.getOrNull()?.storyId.orEmpty()
        if (!storyId.startsWith("6900_")) {
            actions += "PK 未开成（${started.describe()}）"
            return stateIn.bump("pk-attempt-fail")
        }
        var state = stateIn.markMine(storyId)
        val (counted, _) = state.countTaskOnce(storyId, "pk", 0)
        state = counted.addEvent(PetTimelineEvent(nowMs, "pk", opponent.displayName, 8))
        actions += "PK 开始：${opponent.displayName}（战力 ${opponent.power} / 我方 $ownPower）"
        env.sleepQuietly(env.random.nextLong(8_500L, 10_500L))
        var r = PetResult.write { apis.story.recall(storyId) }
        if (r is PetResult.Rejected) r = PetResult.write { apis.story.settle(storyId) }
        var outcome = r.getOrNull()
        if (outcome == null || outcome.pkWon == null) {
            outcome = PetResult.read { apis.story.settlementOutcome(storyId, nowMs) }.getOrNull()
        }
        if (outcome == null || (outcome.empty && outcome.pkWon == null)) {
            actions += "PK 结算未确认（${r.describe()}），下一轮再收"
            return state.copy(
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
        state = state.markSettled(storyId).copy(pending = null)
        if (!outcome.empty) state = story.recordOutcome(state, outcome)
        val record = PetPkRecord(
            uin = opponent.uin,
            name = opponent.displayName,
            won = outcome.pkWon,
            power = opponent.power,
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
        return state.copy(nextWakeAtMs = nowMs + 5_000L)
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
            val st = PetResult.read { apis.friend.status(active.uin, active.petId) }.getOrNull()
            if (st == null || st.hireable) {
                out += active
                actions += "复用雇佣对象 ${active.name.ifBlank { active.uin }}"
            } else {
                next = next.copy(activeHire = null)
                actions += "已建立的雇佣对象不可雇（${st.reason}），重新挑人"
            }
        }
        if (out.isEmpty()) {
            val pool = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
                .filter {
                    it.uin != apis.selfUin() && it.petId.isNotEmpty() &&
                        FriendLists.allows(it.uin, cfg.hireList, cfg.hireListMode)
                }
            val ranked = if (targetCareer > 0) {
                pool.take(20).map { friend ->
                    val cap = PetResult.read { apis.story.jobs(targetCareer, friend.petId) }.getOrNull()
                        ?.map { PetSceneEconomics.parseJob(it, targetCareer) }
                        ?.filter { targetDurationMin <= 0 || it.durationMin == targetDurationMin }
                        ?.maxOfOrNull { it.hireBonusCap } ?: -1
                    friend to cap
                }.sortedByDescending { it.second }
            } else {
                pool.map { it to -1 }
            }
            for ((friend, cap) in ranked.take(cfg.hireProbeLimit.coerceAtLeast(1))) {
                val st = PetResult.read { apis.friend.status(friend.uin, friend.petId) }.getOrNull()
                if (st?.hireable == true) {
                    out += PetHireRef(friend.uin, friend.petId, friend.displayName)
                    if (cap >= 0) actions += "雇佣候选 ${friend.displayName} 加成上限 $cap"
                }
            }
            if (out.isEmpty()) actions += "好友池里没有可雇对象"
        }
        return next to out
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
        for (friend in pool.filter {
            it.uin != apis.selfUin() &&
                FriendLists.allows(it.uin, cfg.friendList, cfg.friendListMode) &&
                it.uin !in stateIn.pkExcludedUins &&
                (!cfg.patSparkOnly || stateIn.sparkRoster.any { s -> s.uin == it.uin })
        }.shuffled(env.random).take(cfg.friendMaxPerCycle)) {
            if (cfg.friendVisit) {
                val r = PetResult.write { apis.friend.visit(friend.uin, friend.petId) }
                if (r.ok) { visited++; state = state.bump("friend_visit") }
                env.jitter()
            }
            if (cfg.friendPoke) {
                val r = PetResult.write { apis.friend.poke(friend.uin) }
                when {
                    r.ok -> { poked++; state = state.bump("friend_poke") }
                    r is PetResult.Rejected && r.code == PetProto.CODE_POKE_REPEAT -> Unit
                }
                env.jitter()
            }
            if (cfg.friendPat) {
                val r = PetResult.write { apis.friend.pat(friend.uin, friend.petId) }
                if (r.ok) { patted++; state = state.bump("friend_pat") }
                env.jitter()
            }
            if (cfg.coinBagEnabled && friend.bagId.isNotEmpty() && friend.bagId !in state.claimedCoinBags &&
                (cfg.coinBagMaxPerDay < 0 || state.count("coin_bag") < cfg.coinBagMaxPerDay)
            ) {
                val r = PetResult.write { apis.friend.openCoinBag(friend.petId, friend.bagId) }
                if (r.ok) {
                    state = state.copy(claimedCoinBags = (state.claimedCoinBags + friend.bagId).takeLast(PetAccountState.MAX_CLAIMED_BAGS))
                    state = state.bump("coin_bag")
                }
            }
        }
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
            if (cfg.friendOneClickEnabled) {
                val r = PetResult.write { apis.friend.oneClickCare(friend.petId) }
                if (r.getOrNull() == true) {
                    state = state.bump("friend_oneclick")
                    oneClick++
                }
                env.jitter()
                continue
            }
            if (needFeed) {
                val stock = PetResult.read { apis.care.biscuits() }.getOrNull() ?: 0L
                if (stock > 0) {
                    val r = PetResult.write { apis.care.feedFriend(friend.uin, friend.petId) }
                    if (r.ok) {
                        state = state.bump("friend_care")
                        cared++
                        if (cfg.feedPushEnabled) {
                            PetResult.write { apis.care.feedPush(friend.uin) }
                        }
                    }
                    env.jitter()
                }
            }
            if (needBath) {
                val soap = PetResult.read { apis.care.soap() }.getOrNull() ?: 0L
                if (soap > 0) {
                    val r = PetResult.write { apis.care.bath(PetProto.SOAP_ITEM_ID, 1, friend.uin, friend.petId) }
                    if (r.ok) {
                        state = state.bump("friend_care")
                        cared++
                    }
                    env.jitter()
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

    fun maybeSpark(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (!cfg.sparkEnabled) return stateIn
        if (stateIn.lastSparkAtMs > 0 && nowMs - stateIn.lastSparkAtMs < PetRunnerEnv.SPARK_INTERVAL_MS) return stateIn
        var state = stateIn.copy(lastSparkAtMs = nowMs)
        val sparks = PetResult.read { apis.friend.sparks() }.getOrNull().orEmpty()
        if (sparks.isEmpty()) {
            actions += "火花列表为空/读取失败"
            return state
        }
        state = state.copy(
            sparkRoster = sparks.map {
                PetSparkSnapshot(
                    uin = it.uin,
                    nick = it.nick,
                    stage = it.stage.name,
                    days = it.days,
                    gapDays = it.gapDays,
                    pokedToday = it.pokedToday,
                    text = it.text,
                    atMs = nowMs,
                )
            },
            sparkRosterAtMs = nowMs,
        )
        state = state.withSparkFriendHistory(
            day = state.day,
            rows = sparks.map {
                PetSparkFriendHistory(
                    day = state.day,
                    uin = it.uin,
                    nick = it.nick,
                    stage = it.stage.name,
                    days = it.days,
                    gapDays = it.gapDays,
                    pokedToday = it.pokedToday,
                    atRisk = it.stage == SparkStage.REKINDLE &&
                        (it.gapDays < 0 || it.gapDays >= SparkPolicy.REMIND_GAP),
                )
            },
        )

        val atRisk = SparkPolicy.atRisk(sparks, cfg.sparkBlacklist.toSet(), cfg.sparkListMode)
        state = if (cfg.sparkRemindOn && atRisk.isNotEmpty()) {
            state.withAlert(
                id = "spark",
                text = "火花快断了：${atRisk.take(3).joinToString("、") { "${it.nick.ifBlank { it.uin }}（${it.gapDays}天）" }}",
                nowMs = nowMs,
                level = "info",
            )
        } else {
            state.clearAlert("spark")
        }

        val pool = PetResult.read { apis.friend.pool() }.getOrNull().orEmpty()
        val roster = (if (pool.isNotEmpty()) pool.map { it.uin } else sparks.map { it.uin })
            .filter { it.isNotBlank() }
        val pokedSet = (state.sparkPokedToday + sparks.filter { it.pokedToday }.map { it.uin }).toSet()
        val today = runCatching { LocalDate.parse(state.day).toEpochDay().toInt() }.getOrDefault(0)

        var poked = 0
        val targets = SparkPolicy.dailyTargets(
            roster = roster,
            blacklist = cfg.sparkBlacklist.toSet(),
            pokedToday = pokedSet,
            selfUin = apis.selfUin(),
            sparks = sparks,
            skipToday = state.sparkSkipToday.toSet(),
            lastPokedDay = state.sparkLastPokedDay,
            mode = cfg.sparkListMode,
        )
        for (uin in targets.take(cfg.sparkPerRound.coerceAtLeast(1))) {
            if (cfg.sparkMaxPerDay >= 0 && !PetCaps.allows(state.count("spark"), cfg.sparkMaxPerDay)) break
            val r = PetResult.write { apis.friend.poke(uin) }
            val ok = r.ok || (r is PetResult.Rejected && r.code == PetProto.CODE_POKE_REPEAT)
            if (ok) {
                state = markSparkPoked(state, uin, today)
                poked++
            } else {
                state = state.copy(sparkSkipToday = (state.sparkSkipToday + uin).distinct().takeLast(1000))
            }
            env.jitter()
        }

        if (cfg.sparkReturnEnabled) {
            val visitors = PetResult.read { apis.friend.likeVisitors() }.getOrNull()
            if (visitors != null) {
                val returns = SparkPolicy.returnTargets(
                    enabled = true,
                    visitors = visitors,
                    roster = roster.toSet(),
                    blacklist = cfg.sparkBlacklist.toSet(),
                    pokedToday = (pokedSet + state.sparkPokedToday).toSet(),
                    selfUin = apis.selfUin(),
                    dailyOn = true,
                    mode = cfg.sparkListMode,
                )
                for (uin in returns.take(cfg.sparkPerRound.coerceAtLeast(1))) {
                    if (cfg.sparkMaxPerDay >= 0 && !PetCaps.allows(state.count("spark"), cfg.sparkMaxPerDay)) break
                    val r = PetResult.write { apis.friend.poke(uin) }
                    if (r.ok || (r is PetResult.Rejected && r.code == PetProto.CODE_POKE_REPEAT)) {
                        state = markSparkPoked(state, uin, today, updateRoster = false)
                        poked++
                    }
                    env.jitter()
                }
            }
        }

        val nowTime = Instant.ofEpochMilli(nowMs).atZone(env.zone).toLocalTime()
        if (cfg.sparkTonightOn && sparks.isNotEmpty() && nowTime.hour * 60 + nowTime.minute >= cfg.sparkTonightAtMin.coerceIn(0, 1439)) {
            val visitors = PetResult.read { apis.friend.likeVisitors() }.getOrNull()
            if (visitors != null) {
                val visited = visitors.filter { it.today }.map { it.uin }.toSet()
                val localPoked = state.sparkPokedToday.toSet()
                val misses = sparks.filter {
                    it.stage == SparkStage.LIT &&
                        !it.pokedToday && SparkPolicy.allows(it.uin, cfg.sparkBlacklist.toSet(), cfg.sparkListMode) &&
                        !(it.uin in localPoked && it.uin in visited)
                }
                state = if (misses.isEmpty()) {
                    state.clearAlert("spark_tonight")
                } else {
                    state.withAlert(
                        id = "spark_tonight",
                        text = "今晚 24 点前不互踩，和 ${SparkPolicy.names(misses.map { it.nick.ifBlank { it.uin } })} 的火花会熄灭",
                        nowMs = nowMs,
                        level = "action",
                        incident = misses.map { it.uin }.sorted().joinToString(","),
                    )
                }
            } else {
                actions += "被踩明细读取失败，今晚断火提醒跳过"
            }
        }

        if (poked > 0) actions += "火花互踩 $poked 人"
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
