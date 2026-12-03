package io.github.luna.autosinin.server.pet

import kotlinx.serialization.Serializable

/**
 * 自定义排班（原 `pet/Schedule.kt` + `optimizer/SchedulePlanner.kt` 的服务端简化版）。
 *
 * 只保留服务端能执行的三件事：学习/打工/冒险，每步按“次数/分钟/无限”推进，支持顺序与循环/停止。
 * 原版的例外规则（金币低→去打工、学费不够→暂停等）和按组+时长钉条目暂未迁移。
 */
@Serializable
data class PetScheduleStep(
    val id: String,
    /** study / work / adventure */
    val kind: String,
    /** count / minutes / forever */
    val goal: String = "count",
    val n: Int = 1,
    val enabled: Boolean = true,
    /** 打工职业 type，0=任意。 */
    val career: Long = 0,
    /** 学习属性（力量/智力/魅力/随机），空=任意。 */
    val attr: String = "",
    /** 钉住的时长（分钟），0=自动；sub/组/时长任一可用。 */
    val dur: Int = 0,
    /** 显示用快照。 */
    val groupName: String = "",
    val itemName: String = "",
    /** 钉住的目录 subEventType（0=不钉，兼容旧配置；放末尾保持旧位置参数）。 */
    val sub: Long = 0,
)

@Serializable
data class PetScheduleRule(
    val id: String,
    /** gold_below / study_fee_unaffordable / stamina_below / clean_below / step_unavailable / pay_tired */
    val cond: String,
    val value: Int = 0,
    /** pause / adventure / work / study / care / skip_step */
    val then: String = "skip_step",
)

@Serializable
data class PetSchedule(
    val enabled: Boolean = false,
    /** loop / stop */
    val wrap: String = "loop",
    val steps: List<PetScheduleStep> = emptyList(),
    val rules: List<PetScheduleRule> = emptyList(),
) {
    val usable: Boolean get() = enabled && steps.any { it.enabled }
}

data class ScheduledStep(val index: Int, val step: PetScheduleStep)

object PetSchedulePlanner {

    fun count(state: PetAccountState, id: String): Int =
        state.ledgerStepProgress(id)?.first ?: (state.scheduleStepCount[id] ?: 0)

    fun minutes(state: PetAccountState, id: String): Int =
        state.ledgerStepProgress(id)?.second ?: (state.scheduleStepMinutes[id] ?: 0)

    /** 冒险步按实际用时四舍五入折算分钟（对齐 SchedulePlanner.stepMinutesForElapsed）。 */
    fun stepMinutesForElapsed(elapsedSec: Long): Int = ((elapsedSec + 30L) / 60L).toInt().coerceAtLeast(0)

    fun isDone(step: PetScheduleStep, count: Int, minutes: Int): Boolean = when (step.goal) {
        "minutes" -> step.n > 0 && minutes >= step.n
        "forever" -> false
        else -> step.n > 0 && count >= step.n
    }

    /** 当前应执行的步骤；跳过禁用/已完成，按 wrap 处理末尾。 */
    fun current(schedule: PetSchedule, state: PetAccountState): ScheduledStep? {
        if (schedule.steps.isEmpty() || state.scheduleFinished) return null
        var idx = state.scheduleCursor.coerceIn(0, schedule.steps.size - 1)
        repeat(schedule.steps.size) {
            val step = schedule.steps[idx]
            if (step.enabled && !isDone(step, count(state, step.id), minutes(state, step.id))) {
                return ScheduledStep(idx, step)
            }
            if (idx + 1 < schedule.steps.size) {
                idx++
            } else if (schedule.wrap == "stop") {
                return null
            } else {
                idx = 0
            }
        }
        return null
    }

    /** 当前步已完成/做不了时前进一格；末尾按 wrap 决定停止或开新一轮（清空步进度）。 */
    fun advance(schedule: PetSchedule, state: PetAccountState): PetAccountState {
        if (schedule.steps.isEmpty()) return state
        return advanceAt(schedule, state, state.scheduleCursor.coerceIn(0, schedule.steps.size - 1))
    }

    /** 从指定步骤 index 前进（current 跳过禁用步骤时，游标可能还没跟上）。 */
    fun advanceAt(schedule: PetSchedule, state: PetAccountState, index: Int): PetAccountState {
        if (schedule.steps.isEmpty()) return state
        val idx = index.coerceIn(0, schedule.steps.size - 1)
        return if (idx + 1 < schedule.steps.size) {
            state.copy(scheduleCursor = idx + 1)
        } else if (schedule.wrap == "stop") {
            state.copy(scheduleCursor = schedule.steps.size, scheduleFinished = true)
        } else {
            // 对齐 SchedulePlanner.decide：换轮时已完成步骤作废，未完成步骤保留进度迁移进新一轮
            val incomplete = schedule.steps
                .filter { it.enabled && !isDone(it, count(state, it.id), minutes(state, it.id)) }
                .map { it.id }
                .toSet()
            val nextRound = state.scheduleRound + 1
            state.retagStepRound(incomplete, nextRound).copy(
                scheduleCursor = 0,
                scheduleRound = nextRound,
                scheduleStepCount = state.scheduleStepCount.filterKeys { it in incomplete },
                scheduleStepMinutes = state.scheduleStepMinutes.filterKeys { it in incomplete },
            )
        }
    }

    /**
     * 一趟任务成功后记进度；达到目标就前进。次数与分钟都记（分钟用于 minute 目标/展示）。
     * @return 更新后的状态与是否推进了游标
     */
    fun recordStart(
        schedule: PetSchedule,
        state: PetAccountState,
        step: PetScheduleStep,
        taskMinutes: Int,
        alreadyInLedger: Boolean = false,
    ): Pair<PetAccountState, Boolean> {
        val ledgerProgress = if (alreadyInLedger) state.ledgerStepProgress(step.id) else null
        val newCount = ledgerProgress?.first ?: (count(state, step.id) + 1)
        val newMinutes = ledgerProgress?.second ?: (minutes(state, step.id) + taskMinutes.coerceAtLeast(0))
        var next = state.copy(
            scheduleStepCount = state.scheduleStepCount + (step.id to newCount),
            scheduleStepMinutes = state.scheduleStepMinutes + (step.id to newMinutes),
        )
        val done = isDone(step, newCount, newMinutes)
        if (done) {
            val index = schedule.steps.indexOfFirst { it.id == step.id }.coerceAtLeast(0)
            next = advanceAt(schedule, next, index)
        }
        return next to done
    }
}

/** 收输入：步骤 id 去重、数值钳制、无限循环只允许最后一步；规则最多 20 条。 */
fun PetSchedule.sanitizedSchedule(): PetSchedule {
    val safeWrap = if (wrap == "stop") "stop" else "loop"
    val ruleConds = setOf("gold_below", "stamina_below", "clean_below", "study_fee_unaffordable", "step_unavailable", "pay_tired")
    val ruleThens = setOf("pause", "work", "study", "adventure", "care", "skip_step")
    val fixedRules = rules.asSequence()
        .filter { it.cond in ruleConds && it.then in ruleThens }
        .take(20)
        .mapIndexed { i, r -> r.copy(id = r.id.ifBlank { "r$i" }, value = r.value.coerceIn(0, 1_000_000)) }
        .toList()
    if (steps.isEmpty()) return copy(wrap = safeWrap, rules = fixedRules)
    val seen = HashSet<String>()
    val fixed = steps.mapIndexed { i, s0 ->
        var id = s0.id.ifBlank { "s$i" }
        if (!seen.add(id)) {
            var k = 2
            while (!seen.add("$id-$k")) k++
            id = "$id-$k"
        }
        val kind = if (s0.kind in setOf("study", "work", "adventure")) s0.kind else "study"
        val goal = when {
            s0.goal == "forever" && i == steps.lastIndex -> "forever"
            s0.goal == "minutes" -> "minutes"
            else -> "count"
        }
        val n = when (goal) {
            "forever" -> 0
            "minutes" -> s0.n.coerceIn(5, 720)
            else -> s0.n.coerceIn(1, 99)
        }
        s0.copy(
            id = id,
            kind = kind,
            sub = s0.sub.coerceAtLeast(0),
            goal = goal,
            n = n,
            career = s0.career.coerceAtLeast(0),
            attr = s0.attr.take(8),
            dur = s0.dur.coerceIn(0, 720),
            groupName = s0.groupName.take(40),
            itemName = s0.itemName.take(40),
        )
    }
    return copy(wrap = safeWrap, steps = fixed, rules = fixedRules)
}
