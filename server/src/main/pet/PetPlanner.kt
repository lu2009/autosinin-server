package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.Attr
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.SceneOption
import java.time.Instant
import java.time.ZoneId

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
    IDLE,
}

data class PetDecision(
    val kind: PetActionKind,
    val reason: String,
    val option: SceneOption? = null,
    val careerType: Long = 0,
    /** 学习学费（金币）：开工成功后计入模块支出，避免被基线当成用户手动消费。 */
    val costGold: Int = 0,
)

/**
 * 开任务决策（迁移自 `OptimalPlanner` + `DayPlanner` 决策部分，纯函数）。
 *
 * 有目录时优先交给 [PetOptimalPlanner]（数学最优：金币/工分/属性目标 + 疲劳三档折算 + 金币池）；
 * 求解失败/关闭求解器时回退到按目标与跨 8 小时疲劳线折算的贪心。
 */
object PetPlanner {

    fun choose(
        cfg: PetPolicyConfig,
        state: PetAccountState,
        values: PetValuesSnapshot,
        catalog: PetCatalog,
        nowMs: Long,
        windowEndAtMs: Long = 0,
        zone: ZoneId = ZoneId.of("Asia/Shanghai"),
    ): PetDecision {
        val remainingWindowMin = if (windowEndAtMs > nowMs) ((windowEndAtMs - nowMs) / 60_000L).toInt() else Int.MAX_VALUE
        val pinnedJobs = if (cfg.preferCareerType > 0) {
            catalog.jobs.filter { it.careerType == cfg.preferCareerType }.ifEmpty { catalog.jobs }
        } else {
            catalog.jobs
        }
        val jobs = pinnedJobs.filter {
            it.canDo && affordable(it.staminaCost, it.cleanCost, values) && withinWindow(it.durationMin, remainingWindowMin)
        }
        val courses = catalog.courses.filter {
            it.canDo && (it.fee <= 0 || it.fee <= values.gold) &&
                affordable(it.staminaCost, it.cleanCost, values) && withinWindow(it.durationMin, remainingWindowMin)
        }
        val pinnedAdventures = if (cfg.advMode != "only" || cfg.preferAdventureName.isBlank()) {
            catalog.adventures
        } else {
            catalog.adventures.filter { it.name == cfg.preferAdventureName }.ifEmpty { catalog.adventures }
        }
        val adventures = pinnedAdventures.filter {
            it.canDo && affordable(it.staminaCost, it.cleanCost, values) && withinWindow(it.durationMin, remainingWindowMin)
        }
        if (jobs.isEmpty() && courses.isEmpty() && adventures.isEmpty()) {
            return PetDecision(PetActionKind.IDLE, "没有当前可执行的任务（体力/清洁不足或窗口将结束）")
        }

        if (cfg.usePlanner) {
            val solved = solve(cfg, state, values, courses, jobs, adventures, nowMs, zone)
            if (solved != null) return solved
        }
        // 贪心回退严格遵守 reserveGold 预留金币门槛（对齐 DayPlanner.kt）
        val greedyCourses = courses.filter { it.fee <= 0 || (values.gold - it.fee) >= cfg.reserveGold }
        return greedy(cfg, state, greedyCourses, jobs, adventures, state.advTripMinutesByName())
    }

    private fun solve(
        cfg: PetPolicyConfig,
        state: PetAccountState,
        values: PetValuesSnapshot,
        courses: List<CourseInfo>,
        jobs: List<JobInfo>,
        adventures: List<AdventureInfo>,
        nowMs: Long,
        zone: ZoneId,
    ): PetDecision? {
        val local = Instant.ofEpochMilli(nowMs).atZone(zone)
        val nowMin = local.hour * 60 + local.minute
        val dayStart = state.dayStartGold.toInt().takeIf { it > 0 } ?: values.gold.toInt()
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
                    targetGain = attrTargetGain(cfg, it),
                    fee = it.fee,
                    staminaCost = it.staminaCost,
                    cleanCost = it.cleanCost,
                    durationMin = it.durationMin,
                )
            },
            jobs = jobs.map {
                val learnedPts = (
                    state.rewardSamples["w2c${it.careerType}t${it.durationMin}"]?.takeIf { s -> s.count >= 2 && s.points > 0 }
                        ?: state.rewardSamples["w2${it.subEventType}"]?.takeIf { s -> s.count >= 2 && s.points > 0 }
                    )?.let { s -> s.points.toDouble() / s.count }
                PetOptimalPlanner.JobIn(
                    name = it.name,
                    sub = it.subEventType,
                    income = it.income.toDouble(),
                    points = PetOptimalPlanner.jobPoints(it.points, learnedPts),
                    staminaCost = it.staminaCost,
                    cleanCost = it.cleanCost,
                    durationMin = it.durationMin,
                    incomeKnown = it.incomeKnown,
                )
            },
            adventures = adventures.map {
                val nominalMin = if (it.durationSec > 0) it.durationSec / 60.0 else it.durationMin.coerceAtLeast(1).toDouble()
                PetOptimalPlanner.AdventureIn(
                    name = it.name,
                    sub = it.subEventType,
                    // 目录通常不给冒险金币：未知就是 0，不发明收益；需要时用配置的提示值。
                    evGold = if (it.incomeKnown) it.income.toDouble() else cfg.adventureEvGoldHint.toDouble(),
                    cycleMin = state.advTripMinutes(it.name)?.takeIf { m -> m > 0 } ?: nominalMin,
                    staminaCost = it.staminaCost,
                    cleanCost = it.cleanCost,
                )
            },
            studyMinFactor = when (cfg.studyBrake) {
                "full" -> 0.99
                "no10" -> 0.24
                else -> 0.0
            },
            advPoolLeft = PetAdventurePool.left(
                capObserved = state.advCapObserved,
                advGold = state.count("adv_gold"),
                capped = state.count("adv-capped") > 0,
                maxEvGold = adventures.maxOfOrNull {
                    if (it.incomeKnown) it.income.toDouble() else cfg.adventureEvGoldHint.toDouble()
                } ?: 0.0,
            ),
            biscuitPrice = cfg.biscuitPrice,
            soapPrice = cfg.soapPrice,
        )
        val plan = runCatching { PetOptimalPlanner.solve(input, timeBudgetMs = 250) }.getOrNull() ?: return null
        val act = plan.first ?: return null

        // 优先按 subEventType 回查条目（同名不同职业/时长避免错配），缺失时回退按名字匹配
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

        val option: SceneOption = when (act.kind) {
            PetOptimalPlanner.ActKind.STUDY -> matchedCourse?.let { optionOf(it) }
            PetOptimalPlanner.ActKind.WORK -> matchedJob?.let { optionOf(it) }
            PetOptimalPlanner.ActKind.ADVENTURE -> matchedAdv?.let { optionOf(it) }
            else -> null
        } ?: return null
        val kind = when (act.kind) {
            PetOptimalPlanner.ActKind.STUDY -> PetActionKind.START_STUDY
            PetOptimalPlanner.ActKind.WORK -> PetActionKind.START_WORK
            PetOptimalPlanner.ActKind.ADVENTURE -> PetActionKind.START_ADVENTURE
            else -> return null
        }
        return PetDecision(
            kind = kind,
            reason = "求解器选择「${act.name}」：${plan.summary.take(160)}",
            option = option,
            careerType = matchedJob?.careerType ?: 0L,
            costGold = matchedCourse?.fee ?: 0,
        )
    }

    private fun greedy(
        cfg: PetPolicyConfig,
        state: PetAccountState,
        courses: List<CourseInfo>,
        jobs: List<JobInfo>,
        adventures: List<AdventureInfo>,
        tripMinutes: Map<String, Double>,
    ): PetDecision {
        val fatigueMin = state.fatigueMinutes

        // 完整 DayPlanner rate + 跨 8 小时疲劳线折算（crossFactor）
        fun jobScore(j: JobInfo) = PetDayRate.jobRate(j, PetDayRate.crossFactor(j.durationMin, fatigueMin))
        fun courseScore(c: CourseInfo) = PetDayRate.courseRate(c, PetDayRate.crossFactor(c.durationMin, fatigueMin))
        fun advScore(a: AdventureInfo) = PetDayRate.adventureRate(a, tripMinutes[a.name])

        val bestJob = jobs.filter { it.durationMin > 0 && (it.incomeKnown || it.points > 0) }
            .maxByOrNull { jobScore(it) }
        val bestCourse = courses.filter { it.durationMin > 0 }
            .filter { cfg.studyAttr.isBlank() || attrCn(it.attr) == cfg.studyAttr || it.attr == Attr.RANDOM }
            .maxByOrNull { courseScore(it) }
        val bestAdv = adventures.filter { it.durationMin > 0 || it.durationSec > 0 }
            .maxByOrNull { advScore(it) }

        fun rateText(rate: Double) = String.format(java.util.Locale.US, "%.1f/h", rate)
        fun jobDecisionRate(j: JobInfo) = PetDecision(
            PetActionKind.START_WORK,
            "贪心：rate ${rateText(jobScore(j))}「${j.name}」(${j.durationMin}分钟)",
            optionOf(j),
            j.careerType,
        )
        fun courseDecisionRate(c: CourseInfo) = PetDecision(
            PetActionKind.START_STUDY,
            "贪心：rate ${rateText(courseScore(c))}「${c.name}」(${c.durationMin}分钟)",
            optionOf(c),
            costGold = c.fee,
        )
        fun advDecisionRate(a: AdventureInfo) = PetDecision(
            PetActionKind.START_ADVENTURE,
            "贪心：rate ${rateText(advScore(a))}「${a.name}」(${if (a.durationSec in 1..299) "${a.durationSec}秒" else "${a.durationMin}分钟"})",
            optionOf(a),
        )

        // 对齐 DayPlanner：学习/打工优先于冒险，避免短冒险无收益基线抢占学工时段
        return when (cfg.goal) {
            PetGoal.GOLD, PetGoal.POINTS -> when {
                bestJob != null -> jobDecisionRate(bestJob)
                bestCourse != null -> courseDecisionRate(bestCourse)
                bestAdv != null -> advDecisionRate(bestAdv)
                else -> PetDecision(PetActionKind.IDLE, "没有可执行的任务")
            }
            PetGoal.ATTR -> when {
                bestCourse != null -> courseDecisionRate(bestCourse)
                bestJob != null -> jobDecisionRate(bestJob)
                bestAdv != null -> advDecisionRate(bestAdv)
                else -> PetDecision(PetActionKind.IDLE, "没有可执行的任务")
            }
        }
    }

    private fun affordable(staminaCost: Int, cleanCost: Int, values: PetValuesSnapshot): Boolean {
        val staminaOk = staminaCost <= 0 || values.hunger >= staminaCost
        val cleanOk = cleanCost <= 0 || values.clean >= cleanCost
        return staminaOk && cleanOk
    }

    private fun withinWindow(durationMin: Int, remainingWindowMin: Int): Boolean =
        remainingWindowMin == Int.MAX_VALUE || durationMin <= remainingWindowMin

    private fun attrTargetGain(cfg: PetPolicyConfig, c: CourseInfo): Double {
        val want = cfg.studyAttr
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
