package io.github.luna.autosinin.server.pet

import kotlinx.serialization.Serializable
import io.github.luna.autosinin.protocol.pet.Attr
import io.github.luna.autosinin.protocol.pet.SceneOption
import io.github.luna.autosinin.protocol.pet.api.PetApis

/** 只读决策预演结果（对齐 AutoRunner.dryRun）。 */
@Serializable
data class PetDryRunResult(
    val kind: String,
    val reason: String,
    val optionName: String = "",
    val careerType: Long = 0,
    val costGold: Int = 0,
    val fatigueMinutes: Int = 0,
    val penalizedCount: Int = 0,
)

internal fun petAttrName(attr: Attr): String = when (attr) {
    Attr.STRENGTH -> "力量"
    Attr.INTEL -> "智力"
    Attr.CHARM -> "魅力"
    else -> ""
}

internal fun isPetActionCapped(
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

/** 排班步进、目标匹配与例外规则判定纯函数集（从 PetScheduleResolver 拆出）。 */
internal class PetScheduleRules(
    private val care: PetCareAndClaims,
) {
    enum class ScheduleBlock { NONE, NO_SUCH_SUB, NOT_DOABLE, NO_MONEY, QUOTA, PAY_TIRED }

    data class SchedulePick(val decision: PetDecision? = null, val block: ScheduleBlock = ScheduleBlock.NONE)

    data class ScheduleResolution(
        val state: PetAccountState,
        val step: ScheduledStep? = null,
        val decision: PetDecision? = null,
        val stopReason: String? = null,
        /** true = 由例外规则改做的替代任务，开工时不得计入原步骤进度。 */
        val altAction: Boolean = false,
        val blocked: ScheduleBlock = ScheduleBlock.NONE,
    )

    fun payTired(state: PetAccountState, cfg: PetPolicyConfig): Boolean =
        if (cfg.rankMode != PetRankMode.OFF) false
        else state.fatigueMinutes >= cfg.payTiredMinutes ||
            state.count("study-fatigue") > 0 || state.count("work-fatigue") > 0 ||
            state.count("pay-tired-notice") > 0

    fun scheduleRuleFires(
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

    fun attrName(attr: Attr): String = when (attr) {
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
    fun <T> pinnedPool(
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

    fun pickScheduled(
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
                if (isPetActionCapped(cfg, state, "adventure", ignoreAdventureCap = true)) return SchedulePick(block = ScheduleBlock.QUOTA)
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

    fun resolveSchedule(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        catalog: PetCatalog,
        nowMs: Long,
        actions: MutableList<String>,
    ): ScheduleResolution {
        val schedule = cfg.schedule
        var state = stateIn
        val visited = HashSet<Int>()
        var lastBlock = ScheduleBlock.NONE
        var wrappedEmptyRound = false
        repeat(schedule.steps.size + 1) {
            var current = PetSchedulePlanner.current(schedule, state)
            if (current == null && !wrappedEmptyRound && !state.scheduleFinished &&
                schedule.wrap == "loop" && schedule.steps.any { it.enabled }
            ) {
                wrappedEmptyRound = true
                state = PetSchedulePlanner.advanceAt(schedule, state, schedule.steps.lastIndex)
                current = PetSchedulePlanner.current(schedule, state)
            }
            if (current == null) {
                return ScheduleResolution(state, stopReason = "排班没有可执行步骤", blocked = lastBlock)
            }
            if (!visited.add(current.index)) {
                val preserved = state.copy(
                    scheduleCursor = stateIn.scheduleCursor,
                    scheduleRound = stateIn.scheduleRound,
                    scheduleFinished = stateIn.scheduleFinished,
                    scheduleStepCount = stateIn.scheduleStepCount,
                    scheduleStepMinutes = stateIn.scheduleStepMinutes,
                    ledger = stateIn.ledger,
                )
                return ScheduleResolution(preserved, stopReason = "排班所有步骤都做不了", blocked = lastBlock)
            }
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
            lastBlock = block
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
                        step = step.copy(kind = then, career = 0, attr = "", sub = 0L, dur = 0, itemName = ""),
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
        val preserved = if (schedule.wrap == "stop") state else state.copy(
            scheduleCursor = stateIn.scheduleCursor,
            scheduleRound = stateIn.scheduleRound,
            scheduleFinished = stateIn.scheduleFinished,
            scheduleStepCount = stateIn.scheduleStepCount,
            scheduleStepMinutes = stateIn.scheduleStepMinutes,
            ledger = stateIn.ledger,
        )
        return ScheduleResolution(preserved, stopReason = "排班所有步骤都做不了", blocked = lastBlock)
    }

}
