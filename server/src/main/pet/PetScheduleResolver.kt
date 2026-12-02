package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.Attr
import io.github.luna.autosinin.protocol.pet.PetFatigueText
import io.github.luna.autosinin.protocol.pet.PetGateway
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.PetResult
import io.github.luna.autosinin.protocol.pet.StartedStory
import io.github.luna.autosinin.protocol.pet.api.PetApis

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

    private fun pickScheduled(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        catalog: PetCatalog,
        step: PetScheduleStep,
        nowMs: Long,
    ): SchedulePick {
        val windowEnd = env.windowEndAt(apis.session.uin, nowMs)
        return when (step.kind) {
            "study" -> {
                val all = catalog.courses.filter { it.canDo && it.durationMin > 0 }
                val byGroupAndDur = all.filter {
                    (step.attr.isBlank() || attrName(it.attr) == step.attr) &&
                        (step.dur <= 0 || it.durationMin == step.dur)
                }
                val exact = if (step.sub > 0 || step.itemName.isNotBlank()) {
                    byGroupAndDur.filter {
                        (step.sub <= 0 || it.subEventType == step.sub) &&
                            (step.itemName.isBlank() || it.name == step.itemName)
                    }
                } else {
                    byGroupAndDur
                }
                val grouped = exact.ifEmpty { byGroupAndDur }
                if (grouped.isEmpty()) {
                    return SchedulePick(block = if (step.attr.isNotBlank() || step.dur > 0) ScheduleBlock.NO_SUCH_SUB else ScheduleBlock.NOT_DOABLE)
                }
                val budget = (state.values.gold - cfg.reserveGold).coerceAtLeast(0.0)
                val affordable = grouped.filter { it.fee <= 0 || it.fee <= budget }
                if (affordable.isEmpty()) return SchedulePick(block = ScheduleBlock.NO_MONEY)
                val d = PetPlanner.choose(
                    cfg = cfg.copy(goal = PetGoal.ATTR, usePlanner = false, studyAttr = ""),
                    state = state,
                    values = state.values,
                    catalog = PetCatalog(courses = affordable),
                    nowMs = nowMs,
                    windowEndAtMs = windowEnd,
                    zone = env.zone,
                )
                if (d.kind == PetActionKind.IDLE || d.option == null) SchedulePick(block = ScheduleBlock.NOT_DOABLE) else SchedulePick(d)
            }
            "work" -> {
                val all = catalog.jobs.filter { it.canDo && it.durationMin > 0 }
                val byGroupAndDur = all.filter {
                    (step.career <= 0 || it.careerType == step.career) &&
                        (step.dur <= 0 || it.durationMin == step.dur)
                }
                val exact = if (step.sub > 0 || step.itemName.isNotBlank()) {
                    byGroupAndDur.filter {
                        (step.sub <= 0 || it.subEventType == step.sub) &&
                            (step.itemName.isBlank() || it.name == step.itemName)
                    }
                } else {
                    byGroupAndDur
                }
                val grouped = exact.ifEmpty { byGroupAndDur }
                if (grouped.isEmpty()) {
                    return SchedulePick(block = if (step.career > 0 || step.dur > 0) ScheduleBlock.NO_SUCH_SUB else ScheduleBlock.NOT_DOABLE)
                }
                val d = PetPlanner.choose(
                    cfg = cfg.copy(goal = PetGoal.GOLD, usePlanner = false, preferCareerType = 0),
                    state = state,
                    values = state.values,
                    catalog = PetCatalog(jobs = grouped),
                    nowMs = nowMs,
                    windowEndAtMs = windowEnd,
                    zone = env.zone,
                )
                if (d.kind == PetActionKind.IDLE || d.option == null) SchedulePick(block = ScheduleBlock.NOT_DOABLE) else SchedulePick(d)
            }
            "adventure" -> {
                if (capped(cfg, state, "adventure", ignoreAdventureCap = true)) return SchedulePick(block = ScheduleBlock.QUOTA)
                val grouped = catalog.adventures.filter {
                    it.canDo &&
                        (step.sub <= 0 || it.subEventType == step.sub) &&
                        (step.dur <= 0 || it.durationMin == step.dur) &&
                        (step.itemName.isBlank() || it.name == step.itemName)
                }
                if (grouped.isEmpty()) {
                    return SchedulePick(block = if (step.dur > 0 || step.itemName.isNotBlank()) ScheduleBlock.NO_SUCH_SUB else ScheduleBlock.NOT_DOABLE)
                }
                val d = PetPlanner.choose(
                    cfg = cfg.copy(goal = PetGoal.GOLD, usePlanner = false, preferAdventureName = ""),
                    state = state,
                    values = state.values,
                    catalog = PetCatalog(adventures = grouped),
                    nowMs = nowMs,
                    windowEndAtMs = windowEnd,
                    zone = env.zone,
                )
                if (d.kind == PetActionKind.IDLE || d.option == null) SchedulePick(block = ScheduleBlock.NOT_DOABLE) else SchedulePick(d)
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
            val rule = schedule.rules.firstOrNull { scheduleRuleFires(it, step, block, state, cfg) }
            val then = rule?.then ?: "skip_step"
            val label = "排班第${current.index + 1}/${schedule.steps.size}步（${step.kind}）"
            when (then) {
                "pause" -> {
                    actions += "$label 被规则停下：${rule?.cond}（$block）"
                    return ScheduleResolution(state, stopReason = "$label 按规则暂停")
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
                        return ScheduleResolution(state, current, alt.decision)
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
        if (state.pending != null) return state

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

        val catalogCfg = if (scheduled != null) {
            cfg.copy(
                workEnabled = true,
                studyEnabled = true,
                adventureEnabled = true,
                preferCareerType = if (scheduled.step.career > 0) scheduled.step.career else cfg.preferCareerType,
                careerProbeLimit = maxOf(cfg.careerProbeLimit, 50),
            )
        } else {
            cfg
        }
        val loaded = loadCatalog(apis, catalogCfg, state.rewardSamples, state.advEvLive, nowMs)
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
        if (scheduled != null) {
            val resolution = resolveSchedule(apis, cfg, state, catalog, nowMs, actions)
            state = resolution.state
            if (resolution.decision == null) {
                actions += resolution.stopReason ?: "排班暂停"
                val careStop = resolution.stopReason?.contains("先照顾") == true
                return state.copy(nextWakeAtMs = nowMs + if (careStop) 5_000L else cfg.idleRecheckSeconds * 1000L)
            }
            scheduled = resolution.step
            decision = resolution.decision
        } else {
            val mode = cfg.advMode
            val tired = payTired(state, cfg)
            val modeCatalog = when (mode) {
                "only" -> PetCatalog(adventures = catalog.adventures)
                "mix" -> if (tired) PetCatalog(adventures = catalog.adventures) else PetCatalog(courses = catalog.courses)
                "work" -> if (tired) PetCatalog(adventures = catalog.adventures) else PetCatalog(jobs = catalog.jobs)
                else -> catalog
            }
            val rotatedStudyAttr = if (cfg.balancedStudy && (mode == "auto" || mode == "mix")) {
                val available = modeCatalog.courses.filter { it.canDo }.map { it.attr }.toSet()
                attrName(StudyRotation.resolve(state.studyRotationNext, available))
            } else {
                cfg.studyAttr
            }
            val planCfg = when (mode) {
                "mix" -> cfg.copy(goal = PetGoal.ATTR, usePlanner = false, studyAttr = rotatedStudyAttr)
                "work" -> cfg.copy(goal = PetGoal.GOLD, usePlanner = false)
                else -> if (rotatedStudyAttr != cfg.studyAttr) cfg.copy(studyAttr = rotatedStudyAttr) else cfg
            }
            decision = PetPlanner.choose(
                cfg = planCfg,
                state = state,
                values = state.values,
                catalog = modeCatalog,
                nowMs = nowMs,
                windowEndAtMs = env.windowEndAt(apis.session.uin, nowMs),
                zone = env.zone,
            )
        }
        actions += if (scheduled != null) {
            "排班 第${scheduled.index + 1}/${schedule.steps.size}步：${decision.reason}"
        } else {
            "决策：${decision.reason}"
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
        val attempts: List<PetHireRef?> =
            if (kindKey == "work" && hireCandidates.isNotEmpty()) hireCandidates + null else listOf(null)
        for (candidate in attempts) {
            val r = when (kindKey) {
                "study" -> PetResult.write { apis.story.startSchool(option) }
                "work" -> PetResult.write {
                    apis.story.startWork(option, candidate?.let { it.uin to it.petId })
                }
                else -> PetResult.write { apis.story.startAdventure(option) }
            }
            if (r is PetResult.Rejected && candidate != null) {
                actions += "雇佣 ${candidate.name.ifBlank { candidate.uin }} 开工被拒（${r.describe()}），换下一位"
                continue
            }
            started = r
            hiredUsed = candidate
            break
        }
        val startResult = started ?: return claimed.copy(nextWakeAtMs = nowMs + PetRunnerEnv.FAIL_BACKOFF_MS)
        val story = startResult.getOrNull()
        if (story == null || story.storyId.isEmpty()) {
            val failureText = startResult.describe()
            val rejected = startResult is PetResult.Rejected
            actions += if (rejected) "开始$kindKey 失败：$failureText" else "开始$kindKey 已发出未确认：$failureText"
            val fatigue = if (rejected) PetFatigueText.detect(failureText, option.unavailableReason) else null
            val careerGate = startResult is PetResult.Rejected && (
                startResult.code in PetProto.CAREER_GATE_CODES ||
                    failureText.contains("未达到该职业参与要求")
                )
            if (careerGate) {
                actions += "职业门禁：$kindKey career=${decision.careerType} 今天不再试该职业"
            }
            val newCounters = buildMap {
                putAll(state.counters)
                if (fatigue != null) put("$kindKey-fatigue", (get("$kindKey-fatigue") ?: 0) + 1)
                if (careerGate) put("career-gate-${decision.careerType}", (get("career-gate-${decision.careerType}") ?: 0) + 1)
            }
            var failed = claimed.copy(
                counters = newCounters,
                startClaim = if (rejected) null else claimed.startClaim,
                consecutiveFailures = if (rejected) state.consecutiveFailures + 1 else state.consecutiveFailures,
                lastError = (if (fatigue != null) "检测到疲劳：${fatigue.take(60)}" else state.lastError).take(300),
                nextWakeAtMs = nowMs + if (!rejected) 60_000L else if (fatigue != null) cfg.idleRecheckSeconds * 1000L else env.backoffMs(state.consecutiveFailures + 1),
            )
            if (shortAdv) failed = ShortAdventurePace.noteFail(failed, nowMs)
            return failed
        }

        val durationSec = story.durationSeconds.takeIf { it > 0 }
            ?: PetSceneEconomics.durationSecondsOf(option.duration)
        val expectedEnd = nowMs + (if (durationSec > 0) durationSec * 1000L else PetRunnerEnv.DEFAULT_TASK_DURATION_MS)
        val encourageTarget = if (cfg.encourageEnabled) cfg.encourageTimes.coerceIn(0, 10) else 0
        val pending = PetPendingStory(
            storyId = story.storyId,
            kind = kindKey,
            name = option.name,
            dispatchedAtMs = nowMs,
            expectedEndAtMs = expectedEnd,
            durationSec = durationSec,
            subEvent = option.subEventType,
            careerType = decision.careerType,
            hired = hiredUsed != null,
            encourageTarget = encourageTarget,
        )
        var next = claimed.markMine(story.storyId).copy(
            pending = pending,
            startClaim = null,
            consecutiveFailures = 0,
            nextWakeAtMs = expectedEnd + cfg.settleGraceSeconds * 1000L,
            lastAction = "开始${pending.kindCn}「${option.name}」",
        )
        if (hiredUsed != null) {
            next = next.bump("hire").copy(
                hiresToday = next.hiresToday + 1,
                activeHire = PetHireRef(hiredUsed.uin, hiredUsed.petId, hiredUsed.name),
            )
            actions += "雇佣 ${hiredUsed.name.ifBlank { hiredUsed.uin }} 开工"
        } else if (hireCandidates.isNotEmpty()) {
            next = next.copy(activeHire = null)
        }
        val minutes = ((durationSec + 59) / 60).toInt().takeIf { it > 0 }
            ?: PetSceneEconomics.durationMinutes(option.duration)
        val (countedState, counted) = next.countTaskOnce(story.storyId, kindKey, minutes)
        next = countedState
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
        actions += "开始${pending.kindCn}「${option.name}」${env.formatDuration(durationSec)} storyId=${story.storyId.take(24)}"

        if (encourageTarget > 0 && kindKey != "adventure") {
            val r = PetResult.write { apis.story.encourage(story.storyId) }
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

        if (cfg.useTaskItems) {
            next = maybeUseTaskItem(cfg, apis, next, pending, actions)
        }

        if (shortAdv) next = ShortAdventurePace.noteOk(next)

        if (cfg.balancedStudy && scheduled == null && kindKey == "study") {
            val used = catalog.courses.firstOrNull {
                it.subEventType == option.subEventType && it.name == option.name
            }?.attr
            if (used != null) {
                next = next.copy(studyRotationNext = StudyRotation.indexAfter(next.studyRotationNext, used))
            }
        }

        if (scheduled != null) {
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
            if (kindKey != "adventure" && rules.paths.isNotEmpty()) {
                actions += "页面规则未下发事件 $scene（服务端剩余=${rules.serverCount ?: "未知"}），本轮不开新任务"
                return false
            }
            return true
        }
        PetResult.write { apis.story.reportEvent(path.first, path.second, path.third) }
        return true
    }

    fun refreshCatalogNow(uin: String): PetCatalogSnapshot? {
        val cfg = env.store.loadConfig(uin)
        val state = env.store.loadState(uin)
        return runCatching {
            val apis = env.runtime.apis(uin)
            val nowMs = env.clock()
            val fullCfg = cfg.copy(workEnabled = true, studyEnabled = true, adventureEnabled = true, careerProbeLimit = 50)
            val loaded = loadCatalog(apis, fullCfg, state.rewardSamples, state.advEvLive, nowMs)
            val snap = snapshotOf(loaded, nowMs)
            env.store.saveState(uin, state.copy(catalog = snap))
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
