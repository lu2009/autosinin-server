package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.Attr
import io.github.luna.autosinin.protocol.pet.PetFatigueText
import io.github.luna.autosinin.protocol.pet.PetGateway
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.PetResult
import io.github.luna.autosinin.protocol.pet.SceneOption
import io.github.luna.autosinin.protocol.pet.StartedStory
import io.github.luna.autosinin.protocol.pet.api.PetApis

/** 只读决策预演结果（对齐 AutoRunner.dryRun）。 */
data class PetDryRunResult(
    val kind: String,
    val reason: String,
    val optionName: String = "",
    val careerType: Long = 0,
    val costGold: Int = 0,
    val fatigueMinutes: Int = 0,
    val penalizedCount: Int = 0,
)

/** 目录加载、排班/智能决策与开新任务执行。 */
internal class PetScheduleResolver(
    private val env: PetRunnerEnv,
    private val care: PetCareAndClaims,
    private val social: PetSocialRunner,
) {
    private enum class ScheduleBlock { NONE, NO_SUCH_SUB, NOT_DOABLE, NO_MONEY, QUOTA, PAY_TIRED }

    private data class SchedulePick(val decision: PetDecision? = null, val block: ScheduleBlock = ScheduleBlock.NONE)

    private data class ScheduleResolution(
        val state: PetAccountState,
        val step: ScheduledStep? = null,
        val decision: PetDecision? = null,
        val stopReason: String? = null,
        /** true = 由例外规则改做的替代任务，开工时不得计入原步骤进度。 */
        val altAction: Boolean = false,
        val blocked: ScheduleBlock = ScheduleBlock.NONE,
    )

    private fun payTired(state: PetAccountState, cfg: PetPolicyConfig): Boolean =
        state.fatigueMinutes >= cfg.payTiredMinutes ||
            state.count("study-fatigue") > 0 || state.count("work-fatigue") > 0

    private fun scheduleRuleFires(
        rule: PetScheduleRule,
        step: PetScheduleStep,
        block: ScheduleBlock,
        state: PetAccountState,
        cfg: PetPolicyConfig,
    ): Boolean = when (rule.cond) {
        "gold_below" -> state.values.gold < rule.value
        "stamina_below" -> state.values.hunger < rule.value
        "clean_below" -> state.values.clean < rule.value
        "pay_tired" -> payTired(state, cfg)
        "step_unavailable" -> block != ScheduleBlock.NONE
        "study_fee_unaffordable" -> step.kind == "study" && block == ScheduleBlock.NO_MONEY
        else -> false
    }

    private fun attrName(attr: Attr): String = when (attr) {
        Attr.STRENGTH -> "力量"
        Attr.INTEL -> "智力"
        Attr.CHARM -> "魅力"
        Attr.RANDOM -> "随机"
        else -> ""
    }

    /**
     * 钉选步候选集（1:1 移植自 `SchedulePlanner.pinnedPool`）：
     * 按【组+时长】严格匹配；没存 dur 时依次按 sub、itemName 反查目标时长，找不到报 NO_SUCH_SUB。
     */
    private fun <T> pinnedPool(
        step: PetScheduleStep,
        group: List<T>,
        pool: List<T>,
        subOf: (T) -> Long,
        durOf: (T) -> Int,
        nameOf: (T) -> String,
    ): List<T>? {
        if (step.sub <= 0L && step.dur <= 0) return group
        val targetDur = when {
            step.dur > 0 -> step.dur
            else -> group.firstOrNull { subOf(it) == step.sub }?.let(durOf)
                ?: pool.firstOrNull { step.itemName.isNotBlank() && nameOf(it) == step.itemName }?.let(durOf)
        } ?: return null
        return group.filter { durOf(it) == targetDur }.ifEmpty { null }
    }

    private fun pickScheduled(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        catalog: PetCatalog,
        step: PetScheduleStep,
        nowMs: Long,
    ): SchedulePick {
        // 排班是用户指令：无视 penalizedSubs 与 rate<=0，rate 仅用于同一步内择优（对齐 SchedulePlanner.entryFor）
        return when (step.kind) {
            "study" -> {
                val pool = catalog.courses.filter { it.canDo && it.durationMin > 0 }
                if (pool.isEmpty()) return SchedulePick(block = ScheduleBlock.NOT_DOABLE)
                val group = if (step.attr.isBlank()) pool else pool.filter { attrName(it.attr) == step.attr }
                if (group.isEmpty()) return SchedulePick(block = ScheduleBlock.NO_SUCH_SUB)
                val tiered = pinnedPool(step, group, pool, { it.subEventType }, { it.durationMin }, { it.name })
                    ?: return SchedulePick(block = ScheduleBlock.NO_SUCH_SUB)
                val canPay = tiered.filter { it.fee <= 0 || (state.values.gold - it.fee) >= cfg.reserveGold }
                if (canPay.isEmpty()) return SchedulePick(block = ScheduleBlock.NO_MONEY)
                val best = canPay.maxByOrNull { PetDayRate.courseRate(it) } ?: return SchedulePick(block = ScheduleBlock.NOT_DOABLE)
                SchedulePick(
                    PetDecision(
                        kind = PetActionKind.START_STUDY,
                        reason = "排班学习「${best.name}」(${best.durationMin}分钟)",
                        option = SceneOption(best.name, best.subEventType, best.canDo, duration = "${best.durationMin}分钟", reward = ""),
                        costGold = best.fee,
                    ),
                )
            }
            "work" -> {
                val pool = catalog.jobs.filter { it.canDo && it.durationMin > 0 }
                if (pool.isEmpty()) return SchedulePick(block = ScheduleBlock.NOT_DOABLE)
                val group = if (step.career <= 0L) pool else pool.filter { it.careerType == step.career }
                if (group.isEmpty()) return SchedulePick(block = ScheduleBlock.NO_SUCH_SUB)
                val tiered = pinnedPool(step, group, pool, { it.subEventType }, { it.durationMin }, { it.name })
                    ?: return SchedulePick(block = ScheduleBlock.NO_SUCH_SUB)
                val best = tiered.maxByOrNull { PetDayRate.jobRate(it) } ?: return SchedulePick(block = ScheduleBlock.NOT_DOABLE)
                SchedulePick(
                    PetDecision(
                        kind = PetActionKind.START_WORK,
                        reason = "排班打工「${best.name}」(${best.durationMin}分钟)",
                        option = SceneOption(best.name, best.subEventType, best.canDo, duration = "${best.durationMin}分钟", reward = ""),
                        careerType = best.careerType,
                    ),
                )
            }
            "adventure" -> {
                if (capped(cfg, state, "adventure", ignoreAdventureCap = true)) return SchedulePick(block = ScheduleBlock.QUOTA)
                val pool = catalog.adventures.filter { it.canDo }
                if (pool.isEmpty()) return SchedulePick(block = ScheduleBlock.NOT_DOABLE)
                val tiered = when {
                    step.itemName.isNotBlank() -> pool.filter { it.name == step.itemName }
                    step.sub > 0L -> pool.filter { it.subEventType == step.sub }
                    else -> pool
                }
                if (tiered.isEmpty()) return SchedulePick(block = ScheduleBlock.NO_SUCH_SUB)
                val tripMinutes = state.advTripMinutesByName()
                val best = tiered.maxByOrNull { PetDayRate.adventureRate(it, tripMinutes[it.name]) }
                    ?: return SchedulePick(block = ScheduleBlock.NOT_DOABLE)
                SchedulePick(
                    PetDecision(
                        kind = PetActionKind.START_ADVENTURE,
                        reason = "排班冒险「${best.name}」",
                        option = SceneOption(best.name, best.subEventType, best.canDo, duration = if (best.durationSec in 1..299) "${best.durationSec}秒" else "${best.durationMin}分钟", reward = ""),
                    ),
                )
            }
            else -> SchedulePick(block = ScheduleBlock.NOT_DOABLE)
        }
    }

    private fun resolveSchedule(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        catalog: PetCatalog,
        nowMs: Long,
        actions: MutableList<String>,
    ): ScheduleResolution {
        val schedule = cfg.schedule
        var state = stateIn
        repeat(schedule.steps.size * 2 + 1) {
            val current = PetSchedulePlanner.current(schedule, state)
                ?: return ScheduleResolution(state, stopReason = "排班没有可执行步骤")
            val step = current.step
            val tiredBlock = step.kind != "adventure" && payTired(state, cfg) &&
                schedule.rules.any { it.cond == "pay_tired" }
            val pick = if (tiredBlock) SchedulePick(block = ScheduleBlock.PAY_TIRED) else pickScheduled(
                apis = apis,
                cfg = cfg,
                state = state,
                catalog = catalog,
                step = step,
                nowMs = nowMs,
            )
            if (pick.decision != null) return ScheduleResolution(state, current, pick.decision)
            val block = pick.block
            if (block == ScheduleBlock.NO_MONEY && step.kind == "study" && state.count("sch-fee-alert") == 0) {
                val course = catalog.courses.firstOrNull { step.sub > 0L && it.subEventType == step.sub }
                    ?: catalog.courses.firstOrNull { step.itemName.isNotBlank() && it.name == step.itemName }
                    ?: catalog.courses.filter {
                        (step.attr.isBlank() || attrName(it.attr) == step.attr) && (step.dur <= 0 || it.durationMin == step.dur)
                    }.minByOrNull { it.fee }
                val feeText = "学费不够：「${course?.name ?: (step.attr.ifBlank { "本学院" } + "的课")}」要 ${course?.fee ?: 0}，金币只有 ${state.values.gold.toInt()}（还要留 ${cfg.reserveGold}）。已按排班规则继续。"
                state = state.bump("sch-fee-alert").withAlert(id = "fee", text = feeText, nowMs = nowMs, level = "action")
                actions += feeText
            }
            val rule = schedule.rules.firstOrNull { scheduleRuleFires(it, step, block, state, cfg) }
            val then = rule?.then ?: "skip_step"
            val label = "排班第${current.index + 1}/${schedule.steps.size}步（${step.kind}）"
            when (then) {
                "pause" -> {
                    actions += "$label 被规则停下：${rule?.cond}（$block）"
                    return ScheduleResolution(state, stopReason = "$label 按规则暂停", blocked = block)
                }
                "care" -> {
                    val before = state.values
                    if (cfg.careEnabled &&
                        (before.hunger < cfg.feedThreshold || before.clean < cfg.cleanThreshold)
                    ) {
                        actions += "$label 做不了（$block），规则要求先照顾"
                        val cared = care.runCare(apis, cfg, state, nowMs, actions)
                        if (cared.values.hunger > before.hunger || cared.values.clean > before.clean) {
                            return ScheduleResolution(cared, stopReason = "$label 规则要求先照顾")
                        }
                        actions += "$label 先照顾没有生效，继续按跳过处理"
                    }
                }
                "work", "study", "adventure" -> {
                    val alt = pickScheduled(
                        apis = apis,
                        cfg = cfg,
                        state = state,
                        catalog = catalog,
                        step = step.copy(kind = then, career = 0, attr = "", dur = 0, itemName = ""),
                        nowMs = nowMs,
                    )
                    if (alt.decision != null) {
                        actions += "$label 做不了（$block），规则改做${then}"
                        return ScheduleResolution(state, current, alt.decision, altAction = true, blocked = block)
                    }
                }
                else -> Unit
            }
            actions += "$label 做不了（$block），按规则跳过"
            state = PetSchedulePlanner.advanceAt(schedule, state, current.index)
        }
        return ScheduleResolution(state, stopReason = "排班所有步骤都做不了")
    }

    fun maybeStart(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        var state = stateIn
        if (state.pending != null) {
            if (state.pending.expectedEndAtMs > nowMs) {
                return state.copy(nextWakeAtMs = minOf(state.nextWakeAtMs.takeIf { it > nowMs } ?: Long.MAX_VALUE, nowMs + 30_000L))
            }
            return state
        }

        state.startClaim?.let { claim ->
            if (!claim.expired(nowMs)) {
                actions += "上一笔开工未确认（${claim.kind}「${claim.name}」），等待状态认领"
                return state.copy(nextWakeAtMs = nowMs + 60_000L)
            }
            state = state.copy(startClaim = null)
        }

        val gapWait = env.taskGapWaitMs(cfg, state, nowMs)
        if (gapWait > 0) {
            actions += "任务间隔：${(gapWait + 999) / 1000}s 后再开下一件"
            return state.copy(nextWakeAtMs = nowMs + gapWait)
        }

        val schedule = cfg.schedule
        var scheduled = if (schedule.usable) PetSchedulePlanner.current(schedule, state) else null
        if (schedule.usable && scheduled == null) {
            if (state.scheduleFinished) {
                actions += "排班今日已结束"
                return state.copy(nextWakeAtMs = nowMs + cfg.idleRecheckSeconds * 1000L)
            }
            state = PetSchedulePlanner.advance(schedule, state)
            actions += "排班当前步已完成，前进到下一步"
            return state.copy(nextWakeAtMs = nowMs + 5_000L)
        }

        val rosterCareers = if (scheduled != null) {
            schedule.steps.filter { it.kind == "work" && it.career > 0L }.map { it.career }.toSet()
        } else emptySet()
        val catalogCfg = if (scheduled != null) {
            cfg.copy(workEnabled = true, studyEnabled = true, adventureEnabled = true)
        } else cfg
        val readRes = PetCatalogReader.read(
            apis = apis,
            cfg = catalogCfg,
            stateIn = state,
            nowMs = nowMs,
            zone = env.zone,
            extraFocusCareers = rosterCareers,
            log = env.log,
        )
        state = readRes.state
        val loaded = readRes.catalog
        val pay = readRes.pay
        if (pay.allDropped && state.count("pay-tired-notice") == 0) {
            state = state.bump("pay-tired-notice").withAlert(
                id = "pay_tired",
                text = "今日学工报酬都比早上低了（宠物疲劳），会按当前报酬自动在学工与冒险之间取舍；明天自动恢复。",
                nowMs = nowMs,
                level = "info",
            )
        }
        val catalog = PetCatalog(
            courses = if (capped(cfg, state, "study")) emptyList() else loaded.courses,
            jobs = if (capped(cfg, state, "work")) emptyList() else loaded.jobs.filter {
                state.count("career-gate-${it.careerType}") == 0
            },
            adventures = if (capped(cfg, state, "adventure", ignoreAdventureCap = scheduled != null)) emptyList() else loaded.adventures,
            careers = loaded.careers,
        )
        state = state.copy(catalog = snapshotOf(catalog, nowMs))
        env.store.saveState(apis.session.uin, state)
        if (catalog.isEmpty) {
            if (scheduled != null) {
                actions += "排班第${scheduled.index + 1}步「${scheduled.step.kind}」没有可用条目，跳过"
                state = PetSchedulePlanner.advance(schedule, state)
                return state.copy(nextWakeAtMs = nowMs + 5_000L)
            }
            actions += "目录为空（次数上限/无可执行课程/岗位/冒险），本轮不派活"
            return state.copy(nextWakeAtMs = nowMs + cfg.idleRecheckSeconds * 1000L)
        }
        val decision: PetDecision
        var scheduleAltAction = false
        if (scheduled != null) {
            val resolution = resolveSchedule(apis, cfg, state, catalog, nowMs, actions)
            state = resolution.state
            if (resolution.decision == null) {
                actions += resolution.stopReason ?: "排班暂停"
                val careStop = resolution.stopReason?.contains("先照顾") == true
                return state.copy(nextWakeAtMs = nowMs + if (careStop) 5_000L else cfg.idleRecheckSeconds * 1000L)
            }
            scheduled = resolution.step
            scheduleAltAction = resolution.altAction
            decision = resolution.decision
        } else {
            val windowEnd = env.windowEndAt(apis.session.uin, nowMs)
            decision = decideNonSchedule(cfg, state, state.values, catalog, pay.penalized, nowMs, windowEnd)
        }
        actions += if (scheduled != null) {
            "排班 第${scheduled.index + 1}/${schedule.steps.size}步：${decision.reason}"
        } else {
            "决策：${decision.reason}"
        }
        if (decision.kind == PetActionKind.CARE) {
            val cared = care.runCare(apis, cfg, state, nowMs, actions)
            return cared.copy(nextWakeAtMs = nowMs + 5_000L)
        }
        if (decision.kind == PetActionKind.PK) {
            return social.maybePk(apis, cfg, state, nowMs, actions).copy(nextWakeAtMs = nowMs + 20_000L)
        }
        if (decision.kind == PetActionKind.IDLE) {
            return state.copy(nextWakeAtMs = nowMs + cfg.idleRecheckSeconds * 1000L)
        }

        val kindKey = when (decision.kind) {
            PetActionKind.START_STUDY -> "study"
            PetActionKind.START_WORK -> "work"
            PetActionKind.START_ADVENTURE -> "adventure"
            else -> return state.copy(nextWakeAtMs = nowMs + cfg.idleRecheckSeconds * 1000L)
        }
        if (capped(cfg, state, kindKey, ignoreAdventureCap = scheduled != null)) {
            actions += "$kindKey 已达每日上限"
            if (scheduled != null) {
                state = PetSchedulePlanner.advance(schedule, state)
                return state.copy(nextWakeAtMs = nowMs + 5_000L)
            }
            return state.copy(nextWakeAtMs = nowMs + cfg.idleRecheckSeconds * 1000L)
        }
        val option = decision.option ?: return state.copy(nextWakeAtMs = nowMs + cfg.idleRecheckSeconds * 1000L)
        val plannedDurationSec = PetSceneEconomics.durationSecondsOf(option.duration)
        val shortAdv = kindKey == "adventure" && plannedDurationSec in 1..ShortAdventurePace.SHORT_ADV_SEC
        if (shortAdv) {
            val wait = ShortAdventurePace.waitMs(state, nowMs, cfg.shortAdvGapSeconds.coerceAtLeast(0) * 1000L)
            if (wait > 0) {
                actions += "短冒险节奏：${(wait + 999) / 1000}s 后再开（连续失败 ${state.shortAdvFails} 次）"
                return state.copy(nextWakeAtMs = nowMs + wait)
            }
            state = ShortAdventurePace.noteSent(state, nowMs)
        }

        if (!pageGate(apis, cfg, kindKey, actions)) {
            return state.copy(nextWakeAtMs = nowMs + PetRunnerEnv.FAIL_BACKOFF_MS)
        }

        // 写前探活（对齐 AutoRunner.startMain）：读不通则不发写，已有在跑任务则转接管
        val probe = PetResult.read { apis.story.status() }
        if (probe !is PetResult.Ok) {
            actions += "写前探活失败（${probe.describe()}），30 秒后重试"
            return state.copy(nextWakeAtMs = nowMs + 30_000L)
        }
        if (probe.value.storyId.isNotEmpty() && probe.value.remainingSeconds > 0L) {
            actions += "写前核对发现服务器已有在跑任务 ${probe.value.storyId.take(24)}，停止下单并转接管"
            return state.copy(nextWakeAtMs = nowMs + 5_000L)
        }

        val hirePlan = if (kindKey == "work") {
            social.planHires(
                apis = apis,
                cfg = cfg,
                state = state,
                actions = actions,
                targetCareer = decision.careerType,
                targetDurationMin = ((plannedDurationSec + 59) / 60).toInt(),
            )
        } else state to emptyList()
        state = hirePlan.first
        val hireCandidates = hirePlan.second

        val claimed = state.copy(
            startClaim = PetStartClaim(
                kind = kindKey,
                name = option.name,
                atMs = nowMs,
                durationSec = plannedDurationSec,
            ),
        )
        var started: PetResult<StartedStory>? = null
        var hiredUsed: PetHireRef? = null
        if (kindKey != "work" || hireCandidates.isEmpty()) {
            started = when (kindKey) {
                "study" -> PetResult.write { apis.story.startSchool(option) }
                "work" -> PetResult.write { apis.story.startWork(option, null) }
                else -> PetResult.write { apis.story.startAdventure(option) }
            }
        } else {
            // 对齐 AutoRunner.startWorkWalking：复用对象被拒后才懒加载全量排名列表逐个尝试，全败再自己开工
            val tried = HashSet<String>()
            var queue: List<PetHireRef> = hireCandidates
            var idx = 0
            var freshLoaded = state.activeHire == null || hireCandidates.firstOrNull()?.uin != state.activeHire?.uin
            while (true) {
                val candidate: PetHireRef? = when {
                    idx < queue.size -> queue[idx++]
                    !freshLoaded -> {
                        freshLoaded = true
                        queue = queue + social.rankFreshHires(
                            apis = apis,
                            cfg = cfg,
                            state = state,
                            actions = actions,
                            targetCareer = decision.careerType,
                            targetDurationMin = ((plannedDurationSec + 59) / 60).toInt(),
                            excludeUins = tried,
                        )
                        continue
                    }
                    else -> null
                }
                if (candidate != null) tried += candidate.uin
                val r = PetResult.write { apis.story.startWork(option, candidate?.let { it.uin to it.petId }) }
                if (r is PetResult.Rejected && candidate != null) {
                    actions += "雇佣 ${candidate.name.ifBlank { candidate.uin }} 开工被拒（${r.describe()}），换下一位"
                    continue
                }
                started = r
                hiredUsed = candidate
                break
            }
        }
        val startResult = started ?: return claimed.copy(nextWakeAtMs = nowMs + PetRunnerEnv.FAIL_BACKOFF_MS)
        val story = startResult.getOrNull()
        var sid = story?.storyId.orEmpty()
        var effDurationSec = story?.durationSeconds?.takeIf { it > 0L } ?: plannedDurationSec
        var effStartSec = story?.startedAt ?: 0L
        var inferred = false
        var finishedAlready = false

        if (sid.isEmpty() && startResult is PetResult.Rejected) {
            val failureText = startResult.describe()
            actions += "开始$kindKey 失败：$failureText"
            val fatigue = PetFatigueText.detect(failureText, option.unavailableReason)
            val careerGate = startResult.code in PetProto.CAREER_GATE_CODES ||
                failureText.contains("未达到该职业参与要求")
            if (careerGate) {
                actions += "职业门禁：$kindKey career=${decision.careerType} 今天不再试该职业"
            }
            val streak = if (startResult.code == state.startRejectCode) state.startRejectStreak + 1 else 1
            val retryDelayMs = PetStartRetry.delayMs(streak)
            val newCounters = buildMap {
                putAll(state.counters)
                if (fatigue != null) put("$kindKey-fatigue", (get("$kindKey-fatigue") ?: 0) + 1)
                if (careerGate) put("career-gate-${decision.careerType}", (get("career-gate-${decision.careerType}") ?: 0) + 1)
            }
            val newFatigueTexts = if (fatigue != null && option.subEventType > 0L) {
                state.fatigueTextSubs + (option.subEventType to fatigue)
            } else state.fatigueTextSubs
            val (invCache, _) = PetCatalogReader.invalidateForReject(state.catalogCache, startResult.code, nowMs)
            var failed = claimed.copy(
                counters = newCounters,
                fatigueTextSubs = newFatigueTexts,
                catalogCache = invCache,
                startClaim = null,
                startRejectCode = startResult.code,
                startRejectStreak = streak,
                consecutiveFailures = state.consecutiveFailures + 1,
                lastError = (if (fatigue != null) "检测到疲劳：${fatigue.take(60)}" else failureText).take(300),
                nextWakeAtMs = nowMs + if (fatigue != null) cfg.idleRecheckSeconds * 1000L else retryDelayMs,
            )
            if (shortAdv) failed = ShortAdventurePace.noteFail(failed, nowMs)
            return failed
        }

        if (sid.isEmpty()) {
            // 空回包/未确认（Unverified）：原地核对 2 次（间隔 6s），绝不重发（对齐 AutoRunner.verifyStart）
            val verified = verifyStart(apis, claimed, kindKey, nowMs)
            if (verified != null) {
                sid = verified.storyId
                inferred = true
                finishedAlready = verified.finished
                if (verified.durationSec > 0L) effDurationSec = verified.durationSec
                if (verified.startSec > 0L) effStartSec = verified.startSec
                actions += "开工回包未确认，核对已生效（${verified.how}）→ sid=${sid.take(24)}"
            } else {
                val n = state.consecutiveFailures + 1
                val backoff = (60_000L shl (n - 1).coerceIn(0, 4)).coerceAtMost(10 * 60_000L)
                val intent = if (scheduled != null && !scheduleAltAction) {
                    PetUnconfirmedIntent(
                        stepId = scheduled.step.id,
                        kind = kindKey,
                        durMin = ((effDurationSec + 59) / 60).toInt().coerceAtLeast(1),
                        sentAtMs = nowMs,
                    )
                } else state.unconfirmedIntent
                actions += "开始$kindKey 已发出但核对未见新任务（${startResult.describe()}），${backoff / 1000}s 后再核对"
                var unconfirmed = claimed.copy(
                    unconfirmedIntent = intent,
                    consecutiveFailures = n,
                    nextWakeAtMs = nowMs + backoff,
                )
                if (shortAdv) unconfirmed = ShortAdventurePace.noteFail(unconfirmed, nowMs)
                return unconfirmed
            }
        }

        val durationSec = effDurationSec.coerceAtLeast(20L)
        val expectedEnd = PetTaskClock.endAt(effStartSec, durationSec, nowMs)
        val encourageTarget = if (!inferred && kindKey != "adventure" && cfg.encourageEnabled) cfg.encourageTimes.coerceIn(0, 10) else 0
        val weatherArmed = !finishedAlready && kindKey == "adventure" && cfg.weatherGuard
        val weatherNextAt = if (weatherArmed) nowMs + PetWeatherCheckPlan.FIRST_AFTER_MS else 0L
        val settleBufferMs = if (kindKey == "adventure") 3_000L else cfg.settleGraceSeconds * 1000L
        val endWakeAt = expectedEnd + settleBufferMs
        val initialWakeAt = when {
            finishedAlready -> nowMs + 3_000L
            weatherArmed -> minOf(endWakeAt, weatherNextAt)
            else -> endWakeAt
        }
        val pending = PetPendingStory(
            storyId = sid,
            kind = kindKey,
            name = option.name,
            dispatchedAtMs = nowMs,
            expectedEndAtMs = expectedEnd,
            durationSec = durationSec,
            subEvent = if (inferred) 0L else option.subEventType,
            careerType = decision.careerType,
            hired = false,
            employerSide = hiredUsed != null && !inferred,
            expectedGain = if (inferred) 0 else when (kindKey) {
                "study" -> catalog.courses.firstOrNull { it.subEventType == option.subEventType && it.name == option.name }?.attrGain ?: 0
                "work" -> catalog.jobs.firstOrNull { it.subEventType == option.subEventType && it.name == option.name }?.points ?: 0
                else -> 0
            },
            stepId = if (scheduled != null && !scheduleAltAction) scheduled.step.id else "",
            encourageTarget = encourageTarget,
            weatherCheckNextAtMs = weatherNextAt,
        )
        var next = claimed.markMine(sid).copy(
            pending = pending,
            startClaim = null,
            unconfirmedIntent = null,
            startRejectCode = 0,
            startRejectStreak = 0,
            consecutiveFailures = 0,
            nextWakeAtMs = initialWakeAt,
            lastAction = "开始${pending.kindCn}「${option.name}」",
        )
        if (hiredUsed != null) {
            val mergedCaps = if (hiredUsed.bonusCaps.isNotEmpty() && decision.careerType > 0L) {
                next.hireBonusCaps + hiredUsed.bonusCaps.mapKeys { (dur, _) -> "${decision.careerType}:$dur" }
            } else next.hireBonusCaps
            next = next.bump("hire").copy(
                hiresToday = next.hiresToday + 1,
                activeHire = PetHireRef(hiredUsed.uin, hiredUsed.petId, hiredUsed.name, hiredUsed.bonusCaps),
                hireBonusCaps = mergedCaps,
            )
            actions += "雇佣 ${hiredUsed.name.ifBlank { hiredUsed.uin }} 开工"
        } else if (hireCandidates.isNotEmpty()) {
            next = next.copy(activeHire = null)
        }
        val minutes = if (kindKey == "adventure") {
            PetSchedulePlanner.stepMinutesForElapsed(durationSec)
        } else {
            ((durationSec + 59) / 60).toInt().takeIf { it > 0 } ?: PetSceneEconomics.durationMinutes(option.duration)
        }
        val wasInLedger = next.inLedger(sid)
        next = next.upsertLedgerRow(
            storyId = sid,
            kind = kindKey,
            startMs = if (effStartSec > 0L) effStartSec * 1000L else nowMs,
            durationSec = durationSec,
            stepId = pending.stepId,
            stepRound = next.scheduleRound,
        )
        val counted = !wasInLedger
        if (counted) {
            next = next.addEvent(
                PetTimelineEvent(
                    atMs = nowMs,
                    kind = kindKey,
                    name = option.name,
                    seconds = durationSec,
                ),
            )
        }
        if (kindKey == "study" && decision.costGold > 0) {
            next = next.noteSpend(decision.costGold.toLong())
        }
        actions += "开始${pending.kindCn}「${option.name}」${env.formatDuration(durationSec)} storyId=${sid.take(24)}"

        if (encourageTarget > 0 && kindKey != "adventure") {
            val r = PetResult.write { apis.story.encourage(sid) }
            if (r.ok) {
                next = next.copy(
                    pending = next.pending?.copy(
                        encouraged = true,
                        encourageDone = 1,
                        lastEncourageAtMs = nowMs,
                    ),
                )
                actions += "鼓励已发送（1/$encourageTarget）"
            } else if (r is PetResult.Rejected) {
                next = next.copy(pending = next.pending?.copy(encourageDone = encourageTarget))
            }
        }

        // 对齐 AutoRunner.maybeUseTaskItem：独立检查 studyItemEnabled / workItemEnabled（兼容旧字段 useTaskItems）
        if (!inferred) next = maybeUseTaskItem(cfg, apis, next, pending, actions)

        if (shortAdv) next = ShortAdventurePace.noteOk(next)

        if (cfg.balancedStudy && scheduled == null && kindKey == "study") {
            val used = catalog.courses.firstOrNull {
                it.subEventType == option.subEventType && it.name == option.name
            }?.attr
            if (used != null) {
                next = next.copy(studyRotationNext = StudyRotation.indexAfter(next.studyRotationNext, used))
            }
        }

        if (scheduled != null && !scheduleAltAction) {
            val (advanced, done) = PetSchedulePlanner.recordStart(
                schedule = schedule,
                state = next,
                step = scheduled.step,
                taskMinutes = minutes,
            )
            next = advanced
            actions += "排班 第${scheduled.index + 1}/${schedule.steps.size}步 ${scheduled.step.kind} ${if (done) "已完成" else "进行中"}"
        }
        return next
    }

    private data class VerifiedStart(
        val storyId: String,
        val how: String,
        val durationSec: Long = 0L,
        val startSec: Long = 0L,
        val finished: Boolean = false,
    )

    private fun verifyStart(
        apis: PetApis,
        state: PetAccountState,
        kindKey: String,
        sentAtMs: Long,
    ): VerifiedStart? {
        val prefixes = when (kindKey) {
            "study" -> setOf("6100")
            "work" -> setOf("6400", "6500")
            else -> setOf("6700")
        }
        repeat(2) { i ->
            if (i > 0) env.sleepQuietly(6_000L)
            val st = PetResult.read { apis.story.status() }.getOrNull()
            if (st != null && st.storyId.isNotEmpty() && st.remainingSeconds > 0L &&
                st.kindPrefix in prefixes && st.storyId != state.pending?.storyId &&
                st.storyId !in state.settledStoryIds
            ) {
                return VerifiedStart(st.storyId, "状态读到 busy", st.durationSeconds, st.startedAt)
            }
            val page = PetResult.read { apis.story.history(pageSize = 5) }.getOrNull()
            val rec = page?.records?.firstOrNull {
                it.storyId.take(4) in prefixes &&
                    it.storyId !in state.settledStoryIds &&
                    !state.isMine(it.storyId)
            }
            if (rec != null && rec.atMs >= sentAtMs - 60_000L) {
                return VerifiedStart(rec.storyId, "出门记录最新一条「${rec.title}」", finished = true)
            }
        }
        return null
    }

    private fun maybeUseTaskItem(
        cfg: PetPolicyConfig,
        apis: PetApis,
        state: PetAccountState,
        pending: PetPendingStory,
        actions: MutableList<String>,
    ): PetAccountState {
        val enabled = when (pending.kind) {
            "study" -> cfg.studyItemEnabled || cfg.useTaskItems
            "work" -> cfg.workItemEnabled || cfg.useTaskItems
            else -> false
        }
        if (!enabled) return state
        val family = if (pending.kind == "study") 356L else if (pending.kind == "work") 357L else return state
        val stack = PetResult.read { apis.item.inventory(family) }.getOrNull()?.firstOrNull { it.count > 0 } ?: return state
        val r = PetResult.write { apis.item.use(family, pending.storyId) }
        when {
            r.ok -> actions += "使用${pending.kindCn}道具「${stack.name}」"
            r is PetResult.Rejected && r.code == 135109 -> actions += "本趟已喝过 1 杯，跳过（${stack.name}）"
            else -> actions += "使用道具未确认：${r.describe()}"
        }
        return state
    }

    private fun pageGate(
        apis: PetApis,
        cfg: PetPolicyConfig,
        kindKey: String,
        actions: MutableList<String>,
    ): Boolean {
        if (!cfg.pageRulesGate) return true
        val scene = PetPlanner.sceneOf(kindKey)
        if (scene == 0L) return true
        val rules = PetResult.read { apis.story.pageRules(PetProto.PAGE_OUTDOOR) }.getOrNull() ?: return true
        val path = rules.paths.firstOrNull { it.first == PetProto.PAGE_OUTDOOR && it.second == scene }
        if (path == null) {
            // 对齐 AutoRunner.kt L958 (strict=false)：有路径就上报，不因页面规则未下发而卡死自动循环
            return true
        }
        PetResult.write { apis.story.reportEvent(path.first, path.second, path.third) }
        return true
    }


    /** 长任务进行中每 30 分钟复查一次目录降效（对齐 AutoRunner.busy PAY_RECHECK_MS）。 */
    fun recheckPayIfDue(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        nowMs: Long,
    ): PetAccountState {
        val pending = state.pending ?: return state
        if (pending.kind == "adventure") return state
        if (state.lastPayRecheckAtMs > 0L && nowMs - state.lastPayRecheckAtMs < 30 * 60_000L) return state
        val res = runCatching {
            PetCatalogReader.read(apis, cfg, state, nowMs, env.zone, readAdventures = false, log = env.log)
        }.getOrNull() ?: return state.copy(lastPayRecheckAtMs = nowMs)
        var next = res.state.copy(lastPayRecheckAtMs = nowMs)
        if (res.pay.allDropped && next.count("pay-tired-notice") == 0) {
            next = next.bump("pay-tired-notice").withAlert(
                id = "pay_tired",
                text = "今日学工报酬都比早上低了（宠物疲劳），会按当前报酬自动在学工与冒险之间取舍；明天自动恢复。",
                nowMs = nowMs,
                level = "info",
            )
        }
        return next
    }

    private fun decideNonSchedule(
        cfg: PetPolicyConfig,
        state: PetAccountState,
        values: PetValuesSnapshot,
        catalog: PetCatalog,
        penalizedSubs: Set<Long>,
        nowMs: Long,
        windowEnd: Long,
    ): PetDecision {
        val mode = cfg.advMode
        val rotatedStudyAttr = if (cfg.balancedStudy && (mode == "auto" || mode == "mix" || mode == "only")) {
            val available = catalog.courses.filter { it.canDo }.map { it.attr }.toSet()
            attrName(StudyRotation.resolve(state.studyRotationNext, available))
        } else {
            cfg.studyAttr
        }
        return when (mode) {
            "only" -> {
                val advOnly = if (!capped(cfg, state, "adventure")) {
                    val scope = if (cfg.preferAdventureName.isBlank()) catalog.adventures
                    else catalog.adventures.filter { it.name == cfg.preferAdventureName }.ifEmpty { catalog.adventures }
                    val remainingMin = if (windowEnd > nowMs) ((windowEnd - nowMs) / 60_000L).toInt() else Int.MAX_VALUE
                    val best = scope.filter { it.canDo && (remainingMin == Int.MAX_VALUE || it.durationMin <= remainingMin) }
                        .maxByOrNull { PetDayRate.adventureRate(it, state.advTripMinutes(it.name)) }
                    best?.let {
                        PetDecision(
                            PetActionKind.START_ADVENTURE,
                            "只冒险模式：「${it.name}」",
                            SceneOption(it.name, it.subEventType, it.canDo, duration = if (it.durationSec in 1..299) "${it.durationSec}秒" else "${it.durationMin}分钟", reward = ""),
                        )
                    }
                } else null
                // 对齐 AutoRunner.decideAdventureOnly：冒险见底/上限/无可用时回退常规 DayPlanner
                advOnly ?: PetPlanner.choose(
                    cfg = cfg.copy(usePlanner = false, studyAttr = rotatedStudyAttr),
                    state = state,
                    values = values,
                    catalog = catalog,
                    nowMs = nowMs,
                    windowEndAtMs = windowEnd,
                    zone = env.zone,
                    penalizedSubs = penalizedSubs,
                )
            }
            "mix" -> PetPlanner.choose(
                cfg = cfg.copy(goal = PetGoal.ATTR, usePlanner = false, studyAttr = rotatedStudyAttr),
                state = state,
                values = values,
                catalog = catalog,
                nowMs = nowMs,
                windowEndAtMs = windowEnd,
                zone = env.zone,
                penalizedSubs = penalizedSubs,
            )
            "work" -> PetPlanner.choose(
                cfg = cfg.copy(goal = PetGoal.GOLD, usePlanner = false, studyAttr = rotatedStudyAttr),
                state = state,
                values = values,
                catalog = catalog,
                nowMs = nowMs,
                windowEndAtMs = windowEnd,
                zone = env.zone,
                penalizedSubs = penalizedSubs,
            )
            else -> PetPlanner.choose(
                cfg = if (rotatedStudyAttr != cfg.studyAttr) cfg.copy(studyAttr = rotatedStudyAttr) else cfg,
                state = state,
                values = values,
                catalog = catalog,
                nowMs = nowMs,
                windowEndAtMs = windowEnd,
                zone = env.zone,
                penalizedSubs = penalizedSubs,
            )
        }
    }

    /** 只读决策预演（不发任何写包、不落盘，对齐 AutoRunner.dryRun）。 */
    fun dryRunPlan(uin: String): PetDryRunResult? {
        val cfg = env.store.loadConfig(uin)
        val state = env.store.loadState(uin)
        val nowMs = env.clock()
        return runCatching {
            val apis = env.runtime.apis(uin)
            val values = PetResult.read { apis.profile.values(withGold = true) }.getOrNull()?.let {
                PetValuesSnapshot(it.feel, it.hunger, it.clean, it.total, it.gold)
            } ?: state.values
            val schedule = cfg.schedule
            val scheduled = if (schedule.usable) PetSchedulePlanner.current(schedule, state) else null
            val rosterCareers = if (scheduled != null) {
                schedule.steps.filter { it.kind == "work" && it.career > 0L }.map { it.career }.toSet()
            } else emptySet()
            val catalogCfg = if (scheduled != null) cfg.copy(workEnabled = true, studyEnabled = true, adventureEnabled = true) else cfg
            val readRes = PetCatalogReader.read(apis, catalogCfg, state, nowMs, env.zone, extraFocusCareers = rosterCareers, log = env.log)
            val catalog = readRes.catalog
            val pay = readRes.pay
            val actions = ArrayList<String>()
            val decision = if (scheduled != null) {
                val res = resolveSchedule(apis, cfg, readRes.state.copy(values = values), catalog, nowMs, actions)
                res.decision ?: PetDecision(PetActionKind.IDLE, res.stopReason ?: "排班暂停")
            } else {
                val windowEnd = env.windowEndAt(uin, nowMs)
                decideNonSchedule(cfg, readRes.state, values, catalog, pay.penalized, nowMs, windowEnd)
            }
            PetDryRunResult(
                kind = decision.kind.name,
                reason = decision.reason,
                optionName = decision.option?.name.orEmpty(),
                careerType = decision.careerType,
                costGold = decision.costGold,
                fatigueMinutes = state.fatigueMinutes,
                penalizedCount = pay.penalized.size,
            )
        }.getOrNull()
    }

    fun refreshCatalogNow(uin: String): PetCatalogSnapshot? {
        val cfg = env.store.loadConfig(uin)
        val state = env.store.loadState(uin)
        return runCatching {
            val apis = env.runtime.apis(uin)
            val nowMs = env.clock()
            val fullCfg = cfg.copy(workEnabled = true, studyEnabled = true, adventureEnabled = true)
            val res = PetCatalogReader.read(apis, fullCfg, state, nowMs, env.zone, forceFull = true, log = env.log)
            val snap = snapshotOf(res.catalog, nowMs)
            env.store.saveState(uin, res.state.copy(catalog = snap))
            snap
        }.onFailure { env.log("PET_CAT", "uin=$uin 刷新目录失败 ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
    }

    private fun snapshotOf(catalog: PetCatalog, nowMs: Long): PetCatalogSnapshot = PetCatalogSnapshot(
        atMs = nowMs,
        careers = catalog.careers,
        courses = catalog.courses.map {
            PetCatalogEntry(it.name, it.subEventType, 0, "", attrName(it.attr), it.durationMin, it.durationSec, it.fee, it.canDo)
        },
        jobs = catalog.jobs.map {
            PetCatalogEntry(it.name, it.subEventType, it.careerType, it.careerName, "", it.durationMin, it.durationSec, 0, it.canDo)
        },
        adventures = catalog.adventures.map {
            PetCatalogEntry(it.name, it.subEventType, 0, "", attrName(it.attr), it.durationMin, it.durationSec, 0, it.canDo)
        },
    )

    private fun loadCatalog(
        apis: PetApis,
        cfg: PetPolicyConfig,
        learned: Map<String, PetRewardSample>,
        advEvLive: Double,
        nowMs: Long,
    ): PetCatalog {
        val courses = if (cfg.studyEnabled) {
            runCatching {
                val stage = apis.story.schoolStage()
                apis.story.courses(stage).map { PetSceneEconomics.parseCourse(it) }
            }.onFailure { env.log(PetRunnerEnv.TAG, "读取课程目录失败：${it.message}") }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val unlockedCareers = ArrayList<PetCareerRef>()
        val jobs = if (cfg.workEnabled) {
            val careers = runCatching { apis.story.careers().filter { it.unlocked } }
                .onFailure { env.log(PetRunnerEnv.TAG, "读取职业总览失败：${it.message}") }
                .getOrDefault(emptyList())
            careers.forEach { c ->
                if (c.careerType > 0) unlockedCareers += PetCareerRef(c.careerType, c.name)
            }
            val ordered = if (cfg.preferCareerType > 0) {
                careers.filter { it.careerType == cfg.preferCareerType }.ifEmpty {
                    env.log(PetRunnerEnv.TAG, "指定的打工职业 ${cfg.preferCareerType} 当前不可用，回退全职业目录")
                    careers
                }
            } else {
                careers
            }
            val collected = ArrayList<JobInfo>()
            var probed = 0
            for (career in ordered) {
                if (probed >= cfg.careerProbeLimit.coerceAtLeast(1)) break
                val list = runCatching {
                    apis.story.jobs(career.careerType)
                        .map { PetSceneEconomics.parseJob(it, career.careerType).copy(careerName = career.name) }
                }.onFailure { e ->
                    val code = (e as? PetGateway.PetServerError)?.code
                    if (code in PetProto.CAREER_GATE_CODES || e.message?.contains("未达到该职业参与要求") == true) {
                        env.log(PetRunnerEnv.TAG, "职业 ${career.name}(${career.careerType}) 未达参与要求，跳过")
                    } else {
                        env.log(PetRunnerEnv.TAG, "职业 ${career.name}(${career.careerType}) 岗位目录失败：${e.message}")
                    }
                }.getOrDefault(emptyList())
                if (list.isNotEmpty()) {
                    collected += list
                    probed++
                }
            }
            collected
        } else {
            emptyList()
        }
        val adventures = if (cfg.adventureEnabled) {
            runCatching {
                apis.story.adventures().map { PetSceneEconomics.parseAdventure(it) }
            }.onFailure { env.log(PetRunnerEnv.TAG, "读取冒险目录失败：${it.message}") }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val learnedJobs = jobs.map { job ->
            val key = "w2c${job.careerType}t${job.durationMin}"
            val byCareer = learned[key]?.takeIf { it.count >= 1 && (it.gold > 0 || it.points > 0) }
            val bySub = learned["w2${job.subEventType}"]?.takeIf { it.count >= 1 && (it.gold > 0 || it.points > 0) }
            val legacy = learned["w${job.durationMin}"]?.takeIf { it.count >= 2 && (it.gold > 0 || it.points > 0) }
            val sample = byCareer ?: bySub ?: legacy
            val avgGold = sample?.takeIf { it.gold > 0 }?.let { it.gold / it.count }
            val avgPoints = sample?.takeIf { it.points > 0 }?.let { (it.points / it.count).toInt() }
            val needGold = avgGold != null && (job.income <= 0 || !job.incomeKnown)
            val needPoints = avgPoints != null && job.points <= 0
            if (needGold || needPoints) {
                job.copy(
                    income = if (needGold) avgGold.toInt() else job.income,
                    incomeKnown = if (needGold) true else job.incomeKnown,
                    incomeLearned = if (needGold) true else job.incomeLearned,
                    points = if (needPoints) avgPoints else job.points,
                )
            } else {
                job
            }
        }
        val learnedAdventures = adventures.map { adv ->
            val key = "a${adv.durationMin}"
            val sample = learned[key]?.takeIf { it.count >= 1 && it.gold > 0 }
            val avg = sample?.let { it.gold / it.count } ?: advEvLive.takeIf { it > 0 }
            if (avg != null && (adv.income <= 0 || !adv.incomeKnown)) {
                adv.copy(income = avg.toInt(), incomeKnown = true)
            } else {
                adv
            }
        }
        env.log(
            PetRunnerEnv.TAG,
            "目录读数 courses=${courses.size} jobs=${learnedJobs.size} adventures=${learnedAdventures.size} learned=${learned.size} @$nowMs",
        )
        return PetCatalog(courses, learnedJobs, learnedAdventures, unlockedCareers)
    }

    private fun capped(
        cfg: PetPolicyConfig,
        state: PetAccountState,
        kindKey: String,
        ignoreAdventureCap: Boolean = false,
    ): Boolean {
        if (state.count("$kindKey-fatigue") > 0) return true
        return when (kindKey) {
            "work" -> cfg.maxWorkPerDay >= 0 && state.count("work") >= cfg.maxWorkPerDay
            "study" -> cfg.maxStudyPerDay >= 0 && state.count("study") >= cfg.maxStudyPerDay
            "adventure" -> (!ignoreAdventureCap && state.count("adv-capped") > 0) ||
                (cfg.maxAdventurePerDay >= 0 && state.count("adventure") >= cfg.maxAdventurePerDay)
            else -> false
        }
    }
}
