package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.PetFatigueText
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.PetResult
import io.github.luna.autosinin.protocol.pet.SceneOption
import io.github.luna.autosinin.protocol.pet.StartedStory
import io.github.luna.autosinin.protocol.pet.api.PetApis

/** 目录加载、排班/智能决策与开新任务执行。 */
internal class PetScheduleResolver(
    private val env: PetRunnerEnv,
    private val care: PetCareAndClaims,
    private val social: PetSocialRunner,
) {
    private val rules = PetScheduleRules(care)
    private val support = PetScheduleCatalogSupport(env)

    /** 长任务进行中每 30 分钟复查一次目录降效（对齐 AutoRunner.busy PAY_RECHECK_MS）。 */
    fun recheckPayIfDue(
        apis: PetApis,
        cfg: PetPolicyConfig,
        state: PetAccountState,
        nowMs: Long,
    ): PetAccountState = support.recheckPayIfDue(apis, cfg, state, nowMs)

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

        val rankActive = cfg.rankMode != PetRankMode.OFF
        val schedule = cfg.schedule
        var scheduled = if (!rankActive && schedule.usable) PetSchedulePlanner.current(schedule, state) else null
        if (!rankActive && schedule.usable && scheduled == null) {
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
        val catalogCfg = when {
            cfg.rankMode == PetRankMode.WORK_POINTS -> cfg.copy(workEnabled = true, adventureEnabled = true)
            cfg.rankMode == PetRankMode.STUDY_CREDITS -> cfg.copy(studyEnabled = true, workEnabled = true, adventureEnabled = true)
            scheduled != null -> cfg.copy(workEnabled = true, studyEnabled = true, adventureEnabled = true)
            else -> cfg
        }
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
            courses = if (cfg.rankMode != PetRankMode.STUDY_CREDITS && support.capped(cfg, state, "study")) emptyList() else loaded.courses,
            jobs = if (cfg.rankMode != PetRankMode.WORK_POINTS && support.capped(cfg, state, "work")) emptyList() else loaded.jobs.filter {
                state.count("career-gate-${it.careerType}") == 0
            },
            adventures = if (support.capped(cfg, state, "adventure", ignoreAdventureCap = scheduled != null)) emptyList() else loaded.adventures,
            careers = loaded.careers,
        )
        state = state.copy(catalog = support.snapshotOf(catalog, nowMs))
        env.store.saveState(apis.session.uin, state)
        if (catalog.isEmpty && scheduled == null) {
            actions += "目录为空（次数上限/无可执行课程/岗位/冒险），本轮不派活"
            return state.copy(nextWakeAtMs = nowMs + cfg.idleRecheckSeconds * 1000L)
        }
        val decision: PetDecision
        var scheduleAltAction = false
        if (scheduled != null) {
            val resolution = rules.resolveSchedule(apis, cfg, state, catalog, nowMs, actions)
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
            val (cared, retry30s) = if (decision.careKind == "feed" || decision.careKind == "bath") {
                care.careOnce(apis, cfg, state, decision.careKind, nowMs, actions)
            } else {
                care.runCareWithRetry(apis, cfg, state, nowMs, actions)
            }
            return cared.copy(nextWakeAtMs = nowMs + if (retry30s) 30_000L else 5_000L)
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
        val rankBypassCap = (cfg.rankMode == PetRankMode.WORK_POINTS && kindKey == "work") ||
            (cfg.rankMode == PetRankMode.STUDY_CREDITS && kindKey == "study")
        if (!rankBypassCap && support.capped(cfg, state, kindKey, ignoreAdventureCap = scheduled != null)) {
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

        if (!support.pageGate(apis, cfg, kindKey, actions)) {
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
        val startResult: PetResult<StartedStory>
        var hiredUsed: PetHireRef? = null
        if (kindKey != "work" || hireCandidates.isEmpty()) {
            startResult = when (kindKey) {
                "study" -> PetResult.write { apis.story.startSchool(option) }
                "work" -> PetResult.write { apis.story.startWork(option, null) }
                else -> PetResult.write { apis.story.startAdventure(option) }
            }
        } else {
            // 对齐 AutoRunner.startWorkWalking：复用对象被拒后才懒加载全量排名列表逐个尝试，全败再自己开工
            val tried = HashSet<String>()
            var queue: List<PetHireRef> = hireCandidates
            var idx = 0
            var freshLoaded = state.activeHire == null || hireCandidates.firstOrNull()?.uin != state.activeHire.uin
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
                startResult = r
                hiredUsed = candidate
                break
            }
        }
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
            val verified = support.verifyStart(apis, claimed, kindKey, nowMs)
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
                val encNextAt = EncouragePlan.nextAt(encourageTarget, 1, nowMs)
                next = next.copy(
                    pending = next.pending?.copy(
                        encouraged = true,
                        encourageDone = 1,
                        lastEncourageAtMs = nowMs,
                    ),
                    nextWakeAtMs = if (encNextAt < Long.MAX_VALUE) minOf(next.nextWakeAtMs, encNextAt) else next.nextWakeAtMs,
                )
                actions += "鼓励已发送（1/$encourageTarget）"
            } else if (r is PetResult.Rejected) {
                next = next.copy(pending = next.pending?.copy(encourageDone = encourageTarget))
            }
        }

        // 对齐 AutoRunner.maybeUseTaskItem：独立检查 studyItemEnabled / workItemEnabled（兼容旧字段 useTaskItems）
        if (!inferred) next = support.maybeUseTaskItem(cfg, apis, next, pending, actions)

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
                alreadyInLedger = true,
            )
            next = advanced
            actions += "排班 第${scheduled.index + 1}/${schedule.steps.size}步 ${scheduled.step.kind} ${if (done) "已完成" else "进行中"}"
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
        if (cfg.rankMode != PetRankMode.OFF) {
            return PetPlanner.choose(
                cfg = cfg,
                state = state,
                values = values,
                catalog = catalog,
                nowMs = nowMs,
                windowEndAtMs = windowEnd,
                zone = env.zone,
                penalizedSubs = emptySet(),
            )
        }
        val mode = cfg.advMode
        val rotatedStudyAttr = if (cfg.balancedStudy && (mode == "auto" || mode == "mix" || mode == "only")) {
            val available = catalog.courses.filter { it.canDo }.map { it.attr }.toSet()
            rules.attrName(StudyRotation.resolve(state.studyRotationNext, available))
        } else {
            cfg.studyAttr
        }
        return when (mode) {
            "only" -> {
                val advOnly = if (!support.capped(cfg, state, "adventure")) {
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
            apis.session.adoptPetId(state.petId, state.petName)
            val values = PetResult.read { apis.profile.values(withGold = true) }.getOrNull()?.let {
                PetValuesSnapshot(it.feel, it.hunger, it.clean, it.total, it.gold)
            } ?: state.values
            val rankActive = cfg.rankMode != PetRankMode.OFF
            val schedule = cfg.schedule
            val scheduled = if (!rankActive && schedule.usable) PetSchedulePlanner.current(schedule, state) else null
            val rosterCareers = if (scheduled != null) {
                schedule.steps.filter { it.kind == "work" && it.career > 0L }.map { it.career }.toSet()
            } else emptySet()
            val catalogCfg = when {
                cfg.rankMode == PetRankMode.WORK_POINTS -> cfg.copy(workEnabled = true, adventureEnabled = true)
                cfg.rankMode == PetRankMode.STUDY_CREDITS -> cfg.copy(studyEnabled = true, workEnabled = true, adventureEnabled = true)
                scheduled != null -> cfg.copy(workEnabled = true, studyEnabled = true, adventureEnabled = true)
                else -> cfg
            }
            val readRes = PetCatalogReader.read(apis, catalogCfg, state, nowMs, env.zone, extraFocusCareers = rosterCareers, log = env.log)
            val loaded = readRes.catalog
            val catalog = PetCatalog(
                courses = if (cfg.rankMode != PetRankMode.STUDY_CREDITS && support.capped(cfg, readRes.state, "study")) emptyList() else loaded.courses,
                jobs = if (cfg.rankMode != PetRankMode.WORK_POINTS && support.capped(cfg, readRes.state, "work")) emptyList() else loaded.jobs.filter {
                    readRes.state.count("career-gate-${it.careerType}") == 0
                },
                adventures = if (support.capped(cfg, readRes.state, "adventure", ignoreAdventureCap = scheduled != null)) emptyList() else loaded.adventures,
                careers = loaded.careers,
            )
            val pay = readRes.pay
            val actions = ArrayList<String>()
            val decision = if (scheduled != null) {
                val res = rules.resolveSchedule(apis, cfg, readRes.state.copy(values = values), catalog, nowMs, actions)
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
            apis.session.adoptPetId(state.petId, state.petName)
            val nowMs = env.clock()
            val fullCfg = cfg.copy(workEnabled = true, studyEnabled = true, adventureEnabled = true, preferCareerType = 0L)
            val res = PetCatalogReader.read(apis, fullCfg, state, nowMs, env.zone, forceFull = true, log = env.log)
            val snap = support.snapshotOf(res.catalog, nowMs)
            env.store.saveState(uin, res.state.copy(catalog = snap))
            snap
        }.onFailure { env.log("PET_CAT", "uin=$uin 刷新目录失败 ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
    }

}
