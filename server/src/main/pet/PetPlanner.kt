package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.Attr
import io.github.luna.autosinin.protocol.pet.PetCaps
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.SceneOption
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Semaphore

/** 当前账号本次读数下的可选目录（全部来自服务器实时读数，不落盘）。 */
data class PetCatalog(
    val courses: List<CourseInfo> = emptyList(),
    val jobs: List<JobInfo> = emptyList(),
    val adventures: List<AdventureInfo> = emptyList(),
    val careers: List<PetCareerRef> = emptyList(),
) {
    val isEmpty: Boolean get() = courses.isEmpty() && jobs.isEmpty() && adventures.isEmpty()
}

enum class PetActionKind {
    CARE,
    SETTLE,
    RECALL,
    START_STUDY,
    START_WORK,
    START_ADVENTURE,
    PK,
    IDLE,
}

data class PetDecision(
    val kind: PetActionKind,
    val reason: String,
    val option: SceneOption? = null,
    val careerType: Long = 0,
    /** 学习学费（金币）：开工成功后计入模块支出，避免被基线当成用户手动消费。 */
    val costGold: Int = 0,
    /** kind == CARE 时区分 "feed" / "bath"。 */
    val careKind: String = "",
)

/**
 * 开任务决策。
 *
 * - `usePlanner=true`：进入求解器（含「金币优先·冒险先行」、雇佣定价 `hirePriced`、不提前按体力/学费硬过滤）；
 * - `usePlanner=false`：走完整 `DayPlanner`（学工同池按等效属性/h 横比、`studyTieBreak=1.05`、跨 8h + 文案降权、学工空才由冒险兜底、全空回退 PK）。
 */
object PetPlanner {

    const val STUDY_TIE_BREAK = 1.05

    private const val SOLVE_CACHE_MAX_SIZE = 64
    private const val SOLVE_CACHE_TTL_MS = 5 * 60_000L

    /** 限制重 CPU DP 求解器同时并发数，防止多账号同时到期打满 CPU 与 IO 线程池。 */
    private val solveSemaphore = Semaphore(2, true)

    private data class CachedPlan(
        val plan: PetOptimalPlanner.Plan,
        val cachedAtMs: Long,
    )

    private val solveCacheLock = Any()
    private val solveCache = object : LinkedHashMap<PetOptimalPlanner.Input, CachedPlan>(
        SOLVE_CACHE_MAX_SIZE + 1,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<PetOptimalPlanner.Input, CachedPlan>?): Boolean =
            size > SOLVE_CACHE_MAX_SIZE
    }

    internal fun clearSolveCache() {
        synchronized(solveCacheLock) { solveCache.clear() }
    }

    internal fun solveCacheSize(): Int = synchronized(solveCacheLock) { solveCache.size }

    private fun solveCached(
        input: PetOptimalPlanner.Input,
        nowMs: Long,
        timeBudgetMs: Long = 3000L,
    ): PetOptimalPlanner.Plan? {
        synchronized(solveCacheLock) {
            val hit = solveCache[input]
            if (hit != null && nowMs >= hit.cachedAtMs && nowMs - hit.cachedAtMs <= SOLVE_CACHE_TTL_MS) {
                PetPerfStats.recordDpHit()
                return hit.plan
            }
        }
        solveSemaphore.acquire()
        try {
            synchronized(solveCacheLock) {
                val hit = solveCache[input]
                if (hit != null && nowMs >= hit.cachedAtMs && nowMs - hit.cachedAtMs <= SOLVE_CACHE_TTL_MS) {
                    PetPerfStats.recordDpHit()
                    return hit.plan
                }
            }
            val t0 = System.nanoTime()
            val solved = PetOptimalPlanner.solve(input, timeBudgetMs = timeBudgetMs)
            PetPerfStats.recordDpSolve((System.nanoTime() - t0) / 1_000_000L)
            if (solved != null) {
                synchronized(solveCacheLock) {
                    solveCache[input] = CachedPlan(solved, nowMs)
                }
            }
            return solved
        } finally {
            solveSemaphore.release()
        }
    }

    fun choose(
        cfg: PetPolicyConfig,
        state: PetAccountState,
        values: PetValuesSnapshot,
        catalog: PetCatalog,
        nowMs: Long,
        windowEndAtMs: Long = 0,
        zone: ZoneId = ZoneId.of("Asia/Shanghai"),
        penalizedSubs: Set<Long> = emptySet(),
    ): PetDecision {
        val remainingWindowMin = if (windowEndAtMs > nowMs) ((windowEndAtMs - nowMs) / 60_000L).toInt() else Int.MAX_VALUE
        val pinnedJobs = if (cfg.preferCareerType > 0) {
            catalog.jobs.filter { it.careerType == cfg.preferCareerType }.ifEmpty { catalog.jobs }
        } else {
            catalog.jobs
        }
        val jobs = pinnedJobs.filter { it.canDo && withinWindow(it.durationMin, remainingWindowMin) }
        val courses = catalog.courses.filter { it.canDo && withinWindow(it.durationMin, remainingWindowMin) }
        val isOnlyAdv = cfg.advMode == "only" || (!cfg.workEnabled && !cfg.studyEnabled && cfg.adventureEnabled)
        val pinnedAdventures = if (!isOnlyAdv || cfg.preferAdventureName.isBlank()) {
            catalog.adventures
        } else {
            catalog.adventures.filter { it.name == cfg.preferAdventureName }.ifEmpty { catalog.adventures }
        }
        val adventures = pinnedAdventures.filter { it.canDo && withinWindow(it.durationMin, remainingWindowMin) }
        if (jobs.isEmpty() && courses.isEmpty() && adventures.isEmpty()) {
            return PetDecision(PetActionKind.IDLE, "没有当前可执行的任务（目录无可用或窗口将结束）")
        }

        if (cfg.rankMode != PetRankMode.OFF) {
            return chooseRank(cfg, state, values, courses, jobs, adventures, nowMs)
        }
        if (cfg.usePlanner) {
            val solved = solve(cfg, state, values, courses, jobs, adventures, nowMs, remainingWindowMin, zone)
            if (solved != null) return solved
        }
        return greedy(cfg, state, values, courses, jobs, adventures, state.advTripMinutesByName(), penalizedSubs)
    }

    /**
     * 冲榜模式专用决策（不受疲劳档折算、疲劳文案降权、停课线与工分净亏刹车限制）：
     *  - [PetRankMode.WORK_POINTS]：全天按「工分/分钟」最大化选岗，仅守 [PetPolicyConfig.reserveGold] 底线；
     *  - [PetRankMode.STUDY_CREDITS]：全属性按「学分(=属性增益)/分钟」最大化选课，学费不足时临时回血。
     */
    private fun chooseRank(
        cfg: PetPolicyConfig,
        state: PetAccountState,
        values: PetValuesSnapshot,
        courses: List<CourseInfo>,
        jobs: List<JobInfo>,
        adventures: List<AdventureInfo>,
        nowMs: Long,
    ): PetDecision {
        fun supplyGoldOf(staminaCost: Int, cleanCost: Int): Int {
            val needFeed = if (values.hunger < staminaCost) ((staminaCost - values.hunger.toInt() + 9) / 10) else 0
            val needBath = if (values.clean < cleanCost) ((cleanCost - values.clean.toInt() + 9) / 10) else 0
            return needFeed * cfg.biscuitPrice + needBath * cfg.soapPrice
        }

        fun careBefore(staminaCost: Int, cleanCost: Int, tag: String): PetDecision? {
            if (values.hunger < staminaCost && cfg.careEnabled && !PetGuards.careBlocked(state, PetGuards.KEY_FEED, nowMs)) {
                return PetDecision(PetActionKind.CARE, "${tag}：先补体力（${values.hunger.toInt()} < 需 $staminaCost）再开工", careKind = "feed")
            }
            if (values.clean < cleanCost && cfg.careEnabled && !PetGuards.careBlocked(state, PetGuards.KEY_BATH, nowMs)) {
                return PetDecision(PetActionKind.CARE, "${tag}：先补清洁（${values.clean.toInt()} < 需 $cleanCost）再开工", careKind = "bath")
            }
            return null
        }

        fun jobPointsOf(j: JobInfo): Double =
            if (j.points > 0) j.points.toDouble()
            else state.learnedPointsDouble("hc${j.careerType}t${j.durationMin}", 1)
                ?: state.learnedPointsDouble("h${j.subEventType}", 1)
                ?: 0.0

        fun jobIncomeOf(j: JobInfo): Double =
            if (j.incomeKnown) j.income.toDouble()
            else state.learnedGoldDouble("hc${j.careerType}t${j.durationMin}", 1)
                ?: state.learnedGoldDouble("h${j.subEventType}", 1)
                ?: 0.0

        fun pickRecovery(tag: String): PetDecision? {
            val advCapped = state.count("adv-capped") > 0
            if (cfg.adventureEnabled && !advCapped) {
                val bestAdv = adventures.filter { it.canDo && (it.durationMin > 0 || it.durationSec > 0) }
                    .mapNotNull { a ->
                        val ev = state.adventureEvGold(a.durationMin)
                            ?: (if (a.incomeKnown) a.income.toDouble() else cfg.adventureEvGoldHint.takeIf { it > 0 }?.toDouble())
                            ?: 0.0
                        val nominalSec = if (a.durationSec > 0) a.durationSec else a.durationMin.coerceAtLeast(1) * 60L
                        val cycleMin = state.advTripMinutes(a.name)?.takeIf { it > 0 }
                            ?: ((nominalSec + cfg.taskGapSeconds.coerceAtLeast(0)) / 60.0).coerceAtLeast(0.1)
                        val rate = if (ev > 0.0) ev / cycleMin else 0.0
                        if (rate > 0.0) a to rate else null
                    }
                    .maxByOrNull { it.second }
                    ?.first
                if (bestAdv != null) {
                    careBefore(bestAdv.staminaCost, bestAdv.cleanCost, "$tag[回血]")?.let { return it }
                    return PetDecision(
                        kind = PetActionKind.START_ADVENTURE,
                        reason = "$tag：金币接近预留线，先派冒险「${bestAdv.name}」回血",
                        option = optionOf(bestAdv),
                    )
                }
            }
            val bestEarnJob = jobs.filter { it.canDo && it.durationMin > 0 }
                .maxByOrNull { j ->
                    val net = jobIncomeOf(j) - (j.staminaCost / 10.0 * cfg.biscuitPrice + j.cleanCost / 10.0 * cfg.soapPrice)
                    net / j.durationMin
                }
            if (bestEarnJob != null) {
                val net = jobIncomeOf(bestEarnJob) - (bestEarnJob.staminaCost / 10.0 * cfg.biscuitPrice + bestEarnJob.cleanCost / 10.0 * cfg.soapPrice)
                if (net > 0.0) {
                    careBefore(bestEarnJob.staminaCost, bestEarnJob.cleanCost, "$tag[回血]")?.let { return it }
                    return PetDecision(
                        kind = PetActionKind.START_WORK,
                        reason = "$tag：金币不足且冒险不可用，先派「${bestEarnJob.name}」回血",
                        option = optionOf(bestEarnJob),
                        careerType = bestEarnJob.careerType,
                    )
                }
            }
            return null
        }

        if (cfg.rankMode == PetRankMode.WORK_POINTS) {
            val tag = "冲工分榜(无视疲劳)"
            val validJobs = jobs.filter { it.canDo && it.durationMin > 0 }
            val bestJob = validJobs.sortedWith(
                compareByDescending<JobInfo> { jobPointsOf(it) / it.durationMin }
                    .thenByDescending { jobIncomeOf(it) / it.durationMin }
                    .thenBy { it.durationMin },
            ).firstOrNull()
            if (bestJob == null) {
                return PetDecision(PetActionKind.IDLE, "$tag：当前无可用打工岗位")
            }
            val supplyGold = supplyGoldOf(bestJob.staminaCost, bestJob.cleanCost)
            if (supplyGold > 0 && values.gold - supplyGold < cfg.reserveGold) {
                pickRecovery(tag)?.let { return it }
            }
            careBefore(bestJob.staminaCost, bestJob.cleanCost, tag)?.let { return it }
            val pph = jobPointsOf(bestJob) * 60.0 / bestJob.durationMin
            val rateStr = String.format(java.util.Locale.US, "%.1f", pph)
            return PetDecision(
                kind = PetActionKind.START_WORK,
                reason = "$tag：「${bestJob.name}」(${bestJob.durationMin}分钟，${rateStr} 工分/小时)",
                option = optionOf(bestJob),
                careerType = bestJob.careerType,
            )
        }

        // PetRankMode.STUDY_CREDITS：学分与单课属性增益 1:1，全属性参与比价，同分优先匹配偏好属性
        val tag = "冲学分榜(无视疲劳)"
        val validCourses = courses.filter { it.canDo && it.durationMin > 0 && it.attrGain > 0 }
        if (validCourses.isEmpty()) {
            return PetDecision(PetActionKind.IDLE, "$tag：当前无可用学习课程")
        }
        val preferredAttrCn = if (cfg.balancedStudy) {
            val availableAttrs = validCourses.map { it.attr }.toSet()
            attrCn(StudyRotation.resolve(state.studyRotationNext, availableAttrs))
        } else {
            cfg.studyAttr
        }
        val sortedCourses = validCourses.sortedWith(
            compareByDescending<CourseInfo> { it.attrGain.toDouble() / it.durationMin }
                .thenByDescending { c ->
                    if (preferredAttrCn.isNotBlank() && attrCn(c.attr) == preferredAttrCn) 1 else 0
                }
                .thenBy { it.fee.toDouble() / it.durationMin }
                .thenBy { it.durationMin },
        )
        val topCourse = sortedCourses.first()
        val topRate = topCourse.attrGain.toDouble() / topCourse.durationMin
        val affordableBest = sortedCourses.firstOrNull { c ->
            val needGold = c.fee + supplyGoldOf(c.staminaCost, c.cleanCost)
            values.gold - needGold >= cfg.reserveGold
        }
        val chosen = if (affordableBest != null && (affordableBest.attrGain.toDouble() / affordableBest.durationMin) >= topRate - 1e-9) {
            affordableBest
        } else {
            pickRecovery(tag)?.let { return it }
            affordableBest ?: sortedCourses.firstOrNull { c ->
                values.gold >= c.fee + supplyGoldOf(c.staminaCost, c.cleanCost)
            }
        }
        if (chosen == null) {
            return PetDecision(PetActionKind.IDLE, "$tag：金币不足支付学费且无可回血任务")
        }
        careBefore(chosen.staminaCost, chosen.cleanCost, tag)?.let { return it }
        val cph = chosen.attrGain * 60.0 / chosen.durationMin
        val rateStr = String.format(java.util.Locale.US, "%.1f", cph)
        return PetDecision(
            kind = PetActionKind.START_STUDY,
            reason = "$tag：「${chosen.name}」(${chosen.durationMin}分钟，${rateStr} 学分/小时，学费 ${chosen.fee})",
            option = optionOf(chosen),
            costGold = chosen.fee,
        )
    }

    private fun solve(
        cfg: PetPolicyConfig,
        state: PetAccountState,
        values: PetValuesSnapshot,
        courses: List<CourseInfo>,
        jobs: List<JobInfo>,
        adventures: List<AdventureInfo>,
        nowMs: Long,
        remainingWindowMin: Int,
        zone: ZoneId,
    ): PetDecision? {
        val local = Instant.ofEpochMilli(nowMs).atZone(zone)
        val nowMin = local.hour * 60 + local.minute
        val endMin = if (remainingWindowMin == Int.MAX_VALUE) 1440 else (nowMin + remainingWindowMin).coerceAtMost(1440)
        val dayStart = state.dayStartGold.toInt().takeIf { it >= 0 } ?: values.gold.toInt()
        val advCapped = state.count("adv-capped") > 0

        // 冒险期望来源（对齐 AutoRunner.solverInput）：今日学习均值(minSamples=2) → 昨日活池种子 → 目录值 → 配置提示；全无则不进求解器
        val advIns = adventures.mapNotNull { a ->
            val ev = state.adventureEvGold(a.durationMin)
                ?: (if (a.incomeKnown) a.income.toDouble() else cfg.adventureEvGoldHint.takeIf { it > 0 }?.toDouble())
            ev?.let {
                val nominalSec = if (a.durationSec > 0) a.durationSec else a.durationMin.coerceAtLeast(1) * 60L
                val cycleMin = state.advTripMinutes(a.name)?.takeIf { m -> m > 0 }
                    ?: ((nominalSec + cfg.taskGapSeconds.coerceAtLeast(0)) / 60.0)
                PetOptimalPlanner.AdventureIn(
                    name = a.name,
                    sub = a.subEventType,
                    evGold = it,
                    cycleMin = cycleMin,
                    staminaCost = a.staminaCost,
                    cleanCost = a.cleanCost,
                )
            }
        }

        // 金币优先 · 冒险先行（对齐 AutoRunner.solverDecision L707-716）
        if (cfg.goal == PetGoal.GOLD && !advCapped) {
            val adv = advIns.maxByOrNull { it.evGold / it.cycleMin }
            if (adv != null) {
                if (values.hunger < adv.staminaCost && cfg.careEnabled && !PetGuards.careBlocked(state, PetGuards.KEY_FEED, nowMs)) {
                    return PetDecision(PetActionKind.CARE, "最优调度[金币优先]：冒险先行，先补体力（${values.hunger.toInt()} < 需 ${adv.staminaCost}）", careKind = "feed")
                }
                if (values.clean < adv.cleanCost && cfg.careEnabled && !PetGuards.careBlocked(state, PetGuards.KEY_BATH, nowMs)) {
                    return PetDecision(PetActionKind.CARE, "最优调度[金币优先]：冒险先行，先补清洁（${values.clean.toInt()} < 需 ${adv.cleanCost}）", careKind = "bath")
                }
                val matched = adventures.firstOrNull { adv.sub != 0L && it.subEventType == adv.sub }
                    ?: adventures.firstOrNull { it.name == adv.name }
                if (matched != null) {
                    return PetDecision(
                        kind = PetActionKind.START_ADVENTURE,
                        reason = "最优调度[金币优先]：冒险先行（池子未见底，先派「${matched.name}」），见底后转打工",
                        option = optionOf(matched),
                    )
                }
            }
        }

        val hirePriced = cfg.autoHireFriend && (cfg.hireMaxPerDay < 0 || state.hiresToday < cfg.hireMaxPerDay)
        val effectiveStudyAttr = if (cfg.balancedStudy) {
            val availableAttrs = courses.map { it.attr }.toSet()
            attrCn(StudyRotation.resolve(state.studyRotationNext, availableAttrs))
        } else {
            cfg.studyAttr
        }
        val input = PetOptimalPlanner.Input(
            goal = when (cfg.goal) {
                PetGoal.GOLD -> AutoGoal.GOLD
                PetGoal.POINTS -> AutoGoal.POINTS
                PetGoal.ATTR -> AutoGoal.ATTR
            },
            nowMin = nowMin,
            fatigueMin = state.fatigueMinutes,
            gold = values.gold.toInt(),
            stamina = values.hunger.toInt(),
            clean = values.clean.toInt(),
            dayStartGold = dayStart,
            reserveGold = cfg.reserveGold,
            lossBudget = cfg.attrLossBudget.coerceAtLeast(0),
            courses = courses.map {
                PetOptimalPlanner.CourseIn(
                    name = it.name,
                    sub = it.subEventType,
                    targetGain = attrTargetGain(effectiveStudyAttr, it),
                    fee = it.fee,
                    staminaCost = it.staminaCost,
                    cleanCost = it.cleanCost,
                    durationMin = it.durationMin,
                )
            },
            jobs = jobs.map { j ->
                val hireGold = if (hirePriced) {
                    if (j.incomeKnown) {
                        (j.income + (state.hireBonusCaps["${j.careerType}:${j.durationMin}"] ?: 0)).toDouble()
                    } else {
                        state.learnedGoldDouble("hc${j.careerType}t${j.durationMin}", 1)
                            ?: state.learnedGoldDouble("h${j.subEventType}", 1)
                    }
                } else null
                val hirePoints = if (hirePriced) {
                    state.learnedPointsDouble("hc${j.careerType}t${j.durationMin}", 1)
                        ?: state.learnedPointsDouble("h${j.subEventType}", 1)
                } else null
                PetOptimalPlanner.JobIn(
                    name = j.name,
                    sub = j.subEventType,
                    income = hireGold ?: if (j.incomeKnown) j.income.toDouble() else 0.0,
                    // 自做工工分认目录标称不认学习值（学习值是折后均值，会折两道），仅雇佣价传入 hirePoints
                    points = PetOptimalPlanner.jobPoints(j.points, hirePoints),
                    staminaCost = j.staminaCost,
                    cleanCost = j.cleanCost,
                    durationMin = j.durationMin,
                    incomeKnown = hireGold != null || j.incomeKnown,
                )
            },
            adventures = advIns,
            studyMinFactor = when (cfg.studyBrake) {
                "full" -> 0.99
                "no10" -> 0.24
                else -> 0.0
            },
            advPoolLeft = PetAdventurePool.left(
                capObserved = state.advCapObserved,
                advGold = state.count("adv_gold"),
                capped = advCapped,
                maxEvGold = advIns.maxOfOrNull { it.evGold } ?: 0.0,
            ),
            biscuitPrice = cfg.biscuitPrice,
            soapPrice = cfg.soapPrice,
            endMin = endMin,
        )
        val plan = runCatching { solveCached(input, nowMs = nowMs, timeBudgetMs = 3000L) }.getOrNull() ?: return null
        val act = plan.first ?: return PetDecision(PetActionKind.IDLE, "最优调度：今天没有划算的可行安排")

        val matchedCourse = if (act.kind == PetOptimalPlanner.ActKind.STUDY) {
            courses.firstOrNull { act.sub != 0L && it.subEventType == act.sub }
                ?: courses.firstOrNull { it.name == act.name }
        } else null
        val matchedJob = if (act.kind == PetOptimalPlanner.ActKind.WORK) {
            jobs.firstOrNull { act.sub != 0L && it.subEventType == act.sub }
                ?: jobs.firstOrNull { it.name == act.name }
        } else null
        val matchedAdv = if (act.kind == PetOptimalPlanner.ActKind.ADVENTURE) {
            adventures.firstOrNull { act.sub != 0L && it.subEventType == act.sub }
                ?: adventures.firstOrNull { it.name == act.name }
        } else null

        // 求解器按即时补给建模：实际开工前若体力/清洁不足，先返回 CARE 照料再重解
        val costs: Pair<Int, Int>? = when (act.kind) {
            PetOptimalPlanner.ActKind.STUDY -> matchedCourse?.let { it.staminaCost to it.cleanCost }
            PetOptimalPlanner.ActKind.WORK -> matchedJob?.let { it.staminaCost to it.cleanCost }
            PetOptimalPlanner.ActKind.ADVENTURE -> matchedAdv?.let { it.staminaCost to it.cleanCost }
            PetOptimalPlanner.ActKind.FEED -> return if (cfg.careEnabled && !PetGuards.careBlocked(state, PetGuards.KEY_FEED, nowMs)) {
                PetDecision(PetActionKind.CARE, "最优调度：先补体力", careKind = "feed")
            } else null
            PetOptimalPlanner.ActKind.BATH -> return if (cfg.careEnabled && !PetGuards.careBlocked(state, PetGuards.KEY_BATH, nowMs)) {
                PetDecision(PetActionKind.CARE, "最优调度：先补清洁", careKind = "bath")
            } else null
        }
        if (costs != null && values.hunger < costs.first && cfg.careEnabled && !PetGuards.careBlocked(state, PetGuards.KEY_FEED, nowMs)) {
            return PetDecision(PetActionKind.CARE, "最优调度：先补体力（${values.hunger.toInt()} < 需 ${costs.first}）再开工", careKind = "feed")
        }
        if (costs != null && values.clean < costs.second && cfg.careEnabled && !PetGuards.careBlocked(state, PetGuards.KEY_BATH, nowMs)) {
            return PetDecision(PetActionKind.CARE, "最优调度：先补清洁（${values.clean.toInt()} < 需 ${costs.second}）再开工", careKind = "bath")
        }

        val option: SceneOption = when (act.kind) {
            PetOptimalPlanner.ActKind.STUDY -> matchedCourse?.let { optionOf(it) }
            PetOptimalPlanner.ActKind.WORK -> matchedJob?.let { optionOf(it) }
            PetOptimalPlanner.ActKind.ADVENTURE -> matchedAdv?.let { optionOf(it) }
        } ?: return null
        val kind = when (act.kind) {
            PetOptimalPlanner.ActKind.STUDY -> PetActionKind.START_STUDY
            PetOptimalPlanner.ActKind.WORK -> PetActionKind.START_WORK
            PetOptimalPlanner.ActKind.ADVENTURE -> PetActionKind.START_ADVENTURE
        }
        return PetDecision(
            kind = kind,
            reason = "求解器选择「${act.name}」：${plan.summary.take(160)}",
            option = option,
            careerType = matchedJob?.careerType ?: 0L,
            costGold = matchedCourse?.fee ?: 0,
        )
    }

    /** 完整还原 DayPlanner.decide：学工同池横比、studyTieBreak=1.05、学工全空才由冒险兜底、三边全空回退 PK。 */
    private fun greedy(
        cfg: PetPolicyConfig,
        state: PetAccountState,
        values: PetValuesSnapshot,
        courses: List<CourseInfo>,
        jobs: List<JobInfo>,
        adventures: List<AdventureInfo>,
        tripMinutes: Map<String, Double>,
        penalizedSubs: Set<Long>,
    ): PetDecision {
        val fatigueMin = state.fatigueMinutes
        val textSubs = state.fatigueTextSubs.keys
        val freshCourses = courses.filterNot { it.subEventType in penalizedSubs }
        val freshJobs = jobs.filterNot { it.subEventType in penalizedSubs }

        fun jobScore(j: JobInfo) = PetDayRate.jobRate(j, PetDayRate.crossFactor(j.durationMin, fatigueMin, j.subEventType in textSubs))
        fun courseScore(c: CourseInfo) = PetDayRate.courseRate(c, PetDayRate.crossFactor(c.durationMin, fatigueMin, c.subEventType in textSubs))
        fun advScore(a: AdventureInfo) = PetDayRate.adventureRate(a, tripMinutes[a.name])

        val affordableCourses = freshCourses.filter {
            it.canDo && it.durationMin > 0 && (it.fee <= 0 || (values.gold - it.fee) >= cfg.reserveGold)
        }
        val targetCourses = when {
            cfg.balancedStudy -> {
                val order = StudyRotation.orderFrom(state.studyRotationNext)
                order.firstNotNullOfOrNull { a -> affordableCourses.filter { it.attr == a }.ifEmpty { null } }
                    ?: affordableCourses.filter { it.attr == Attr.RANDOM }
            }
            cfg.studyAttr.isBlank() -> affordableCourses
            else -> affordableCourses.filter { attrCn(it.attr) == cfg.studyAttr }
                .ifEmpty { affordableCourses.filter { it.attr == Attr.RANDOM } }
        }
        val bestCourse = targetCourses.maxByOrNull { courseScore(it) }?.takeIf { courseScore(it) > 0.0 }
        val bestJob = freshJobs.filter { it.canDo && it.durationMin > 0 }
            .maxByOrNull { jobScore(it) }?.takeIf { jobScore(it) > 0.0 }
        val advAllowed = cfg.adventureEnabled && state.count("adv-capped") == 0 &&
            (cfg.maxAdventurePerDay < 0 || state.count("adventure") < cfg.maxAdventurePerDay)
        val bestAdv = if (advAllowed) {
            adventures.filter { it.canDo && (it.durationMin > 0 || it.durationSec > 0) }
                .maxByOrNull { advScore(it) }?.takeIf { advScore(it) > 0.0 }
        } else null

        fun rateText(rate: Double) = String.format(java.util.Locale.US, "%.1f/h", rate)
        fun jobDecision(j: JobInfo, tag: String = "") = PetDecision(
            PetActionKind.START_WORK,
            "${tag}rate ${rateText(jobScore(j))}「${j.name}」(${j.durationMin}分钟)",
            optionOf(j),
            j.careerType,
        )
        fun courseDecision(c: CourseInfo, tag: String = "") = PetDecision(
            PetActionKind.START_STUDY,
            "${tag}rate ${rateText(courseScore(c))}「${c.name}」(${c.durationMin}分钟)",
            optionOf(c),
            costGold = c.fee,
        )
        fun advDecision(a: AdventureInfo, tag: String = "") = PetDecision(
            PetActionKind.START_ADVENTURE,
            "${tag}rate ${rateText(advScore(a))}「${a.name}」(${if (a.durationSec in 1..299) "${a.durationSec}秒" else "${a.durationMin}分钟"})",
            optionOf(a),
        )

        val workFirst = cfg.advMode == "work" || cfg.goal == PetGoal.GOLD || cfg.goal == PetGoal.POINTS
        // 学工池非空时冒险不参比（对齐 DayPlanner L262-263）；学工全空才由冒险兜底
        if (bestCourse != null || bestJob != null) {
            if (workFirst && bestJob != null) return jobDecision(bestJob, "[工作优先] ")
            val studyRate = bestCourse?.let { courseScore(it) } ?: Double.NEGATIVE_INFINITY
            val jobRate = bestJob?.let { jobScore(it) } ?: Double.NEGATIVE_INFINITY
            return when {
                bestCourse != null && studyRate * STUDY_TIE_BREAK >= jobRate -> courseDecision(bestCourse)
                bestJob != null -> jobDecision(bestJob)
                else -> courseDecision(bestCourse!!)
            }
        }
        if (bestAdv != null) return advDecision(bestAdv, "[学工无可用，冒险兜底] ")
        if (cfg.pkEnabled && (cfg.pkMaxPerDay < 0 || PetCaps.allows(state.count("pk"), cfg.pkMaxPerDay))) {
            return PetDecision(PetActionKind.PK, "学工冒险均无可用候选，回退 PK")
        }
        return PetDecision(PetActionKind.IDLE, "没有可执行的任务")
    }

    private fun withinWindow(durationMin: Int, remainingWindowMin: Int): Boolean =
        remainingWindowMin == Int.MAX_VALUE || durationMin <= remainingWindowMin

    private fun attrTargetGain(want: String, c: CourseInfo): Double {
        if (want.isBlank()) return c.attrGain.toDouble()
        return when {
            attrCn(c.attr) == want -> c.attrGain.toDouble()
            c.attr == Attr.RANDOM -> c.attrGain / 3.0
            else -> 0.0
        }
    }

    fun attrCn(a: Attr): String = when (a) {
        Attr.STRENGTH -> "力量"
        Attr.INTEL -> "智力"
        Attr.CHARM -> "魅力"
        Attr.RANDOM -> "随机"
        Attr.NONE -> "属性"
    }

    private fun optionOf(j: JobInfo): SceneOption = SceneOption(
        name = j.name,
        subEventType = j.subEventType,
        canDo = j.canDo,
        duration = "${j.durationMin}分钟",
        reward = "",
    )

    private fun optionOf(c: CourseInfo): SceneOption = SceneOption(
        name = c.name,
        subEventType = c.subEventType,
        canDo = c.canDo,
        duration = "${c.durationMin}分钟",
        reward = "",
    )

    private fun optionOf(a: AdventureInfo): SceneOption = SceneOption(
        name = a.name,
        subEventType = a.subEventType,
        canDo = a.canDo,
        duration = if (a.durationSec in 1..299) "${a.durationSec}秒" else "${a.durationMin}分钟",
        reward = "",
    )

    /** 与 PetProto 的场景号保持同一口径。 */
    fun sceneOf(kind: String): Long = when (kind) {
        "study" -> PetProto.SCENE_SCHOOL
        "work" -> PetProto.SCENE_WORK
        "adventure" -> PetProto.SCENE_ADVENTURE
        "pk" -> PetProto.SCENE_PK
        else -> 0L
    }
}
