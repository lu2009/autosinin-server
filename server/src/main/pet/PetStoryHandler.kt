package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.OutingKind
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.PetResult
import io.github.luna.autosinin.protocol.pet.StoryOutcome
import io.github.luna.autosinin.protocol.pet.StoryStatus
import io.github.luna.autosinin.protocol.pet.api.PetApis

/** 进行中故事的状态推进、认领、外部被雇确认、召回与结算。 */
internal class PetStoryHandler(private val env: PetRunnerEnv) {

    fun handleStory(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        var state = stateIn
        var status = PetResult.read { apis.story.status() }.getOrNull() ?: return state

        state.startClaim?.let { claim ->
            if (claim.expired(nowMs)) {
                state = state.copy(startClaim = null)
                actions += "开工认领已过期（10 分钟）"
            }
        }

        status = fillStoryId(status, state.pending)

        if (status.remainingSeconds > 0) {
            if (status.storyId.isEmpty()) {
                actions += "状态显示任务进行中但缺 storyId，等待下一轮"
                return state.copy(nextWakeAtMs = nowMs + 60_000L)
            }
            val storyId = status.storyId
            val kind = kindOfStory(status)
            var mine = state.isMine(storyId) ||
                (state.pending?.storyId == storyId && state.pending.external == false)

            if (!mine) {
                val claim = state.startClaim
                if (claim != null && claim.matches(kind, "", nowMs)) {
                    state = state.markMine(storyId).copy(startClaim = null)
                    mine = true
                    actions += "认领开工：${claim.kind}「${claim.name}」→ ${storyId.take(24)}"
                }
            }

            var pending = state.pending?.takeIf { it.storyId == storyId }
            if (pending == null) {
                state.pending?.let { prev ->
                    state = spendNoticesOfPrevious(apis, state, prev, nowMs)
                }
                pending = if (mine) {
                    val claim = state.startClaim
                    pendingFromStatus(
                        status = status,
                        kind = kind,
                        external = false,
                        name = claim?.name.orEmpty(),
                        dispatchedAtMs = claim?.atMs ?: 0L,
                        nowMs = nowMs,
                    )
                } else {
                    adoptExternal(apis, status, nowMs)
                }
                state = state.copy(pending = pending)
            } else if (mine && pending.external) {
                pending = pending.copy(external = false)
                state = state.copy(pending = pending)
            } else if (!mine && pending.external && (pending.kind == "unknown" || pending.name.isEmpty())) {
                val detail = PetResult.read { apis.story.detail(storyId) }.getOrNull()
                if (detail != null) {
                    val resolvedKind = detail.kind.tag.takeIf { it.isNotEmpty() } ?: pending.kind
                    val resolvedName = detail.title.ifEmpty { pending.name }
                    if (resolvedKind != pending.kind || resolvedName != pending.name) {
                        pending = pending.copy(kind = resolvedKind, name = resolvedName)
                        state = state.copy(pending = pending)
                    }
                }
            }
            if (mine) state = state.markMine(storyId)

            if (mine && kind != "adventure" &&
                pending.encourageTarget > pending.encourageDone &&
                status.remainingSeconds > cfg.settleGraceSeconds &&
                EncouragePlan.due(pending.encourageTarget, pending.encourageDone, pending.lastEncourageAtMs, nowMs)
            ) {
                val r = PetResult.write { apis.story.encourage(storyId) }
                pending = if (r.ok) {
                    actions += "鼓励已补发（${pending.encourageDone + 1}/${pending.encourageTarget}）"
                    pending.copy(
                        encouraged = true,
                        encourageDone = pending.encourageDone + 1,
                        lastEncourageAtMs = nowMs,
                    )
                } else if (r is PetResult.Rejected) {
                    actions += "鼓励被拒，本趟停止补发"
                    pending.copy(encourageDone = pending.encourageTarget)
                } else {
                    pending
                }
                state = state.copy(pending = pending)
            }

            if (cfg.progressOn && mine && kind != "adventure" &&
                (pending.lastProgressAtMs <= 0L || nowMs - pending.lastProgressAtMs >= 60_000L)
            ) {
                val progress = PetResult.read { apis.story.progress(storyId) }.getOrNull()
                if (progress != null) {
                    pending = pending.copy(
                        lastProgressAtMs = nowMs,
                        narrative = progress.latest.take(200),
                    )
                    state = state.copy(pending = pending)
                }
            }

            var hiredConfirmed = false
            if (!mine && kind == "work" && status.workingState) {
                val confirm = confirmHired(apis, state, status, nowMs, actions)
                state = confirm.first
                hiredConfirmed = confirm.second
                if (hiredConfirmed && !pending.hired) {
                    pending = pending.copy(hired = true)
                    state = state.copy(pending = pending)
                }
            }

            if (mine) {
                val minutes = ((status.durationSeconds + 59) / 60).toInt().takeIf { it > 0 }
                    ?: ((status.remainingSeconds + 59) / 60).toInt()
                val (next, counted) = state.countTaskOnce(storyId, kind, minutes)
                if (counted) {
                    state = next
                    actions += "补记任务次数：$kind ${minutes}分钟"
                }
            }

            if (cfg.weatherGuard && mine && kind == "adventure" &&
                !pending.weatherChecked && status.elapsedSeconds >= PetRunnerEnv.WEATHER_CHECK_AFTER_SEC
            ) {
                val progress = PetResult.read { apis.story.progress(storyId) }.getOrNull()
                pending = pending.copy(weatherChecked = true)
                state = state.copy(pending = pending)
                if (progress?.weatherWarned == true) {
                    return recall(apis, cfg, state, pending, nowMs, "叙事出现天气异常，整趟零金币", actions)
                }
            }

            val reason = PetGuards.recallReason(
                cfg = cfg,
                pending = pending,
                mine = mine,
                hiredConfirmed = hiredConfirmed,
                workingState = status.workingState,
                progress = status.progress,
                remainingSec = status.remainingSeconds,
                weatherWarned = false,
                nowMs = nowMs,
                windowEndAtMs = env.windowEndAt(apis.session.uin, nowMs),
            )
            if (reason != null && kind != "pk") {
                return recall(apis, cfg, state, pending, nowMs, reason, actions)
            }

            if (status.remainingSeconds <= cfg.settleGraceSeconds) {
                return settle(apis, cfg, state, pending, nowMs, actions, activeOnServer = true)
            }

            val expectedEnd = nowMs + status.remainingSeconds * 1000L
            return state.copy(
                pending = pending.copy(
                    expectedEndAtMs = expectedEnd,
                    durationSec = status.durationSeconds.takeIf { it > 0 } ?: pending.durationSec,
                ),
                nextWakeAtMs = nowMs + minOf(status.remainingSeconds, 300L) * 1000L + cfg.settleGraceSeconds * 1000L,
            )
        }

        val startClaim = state.startClaim
        if (state.pending == null && startClaim != null && !startClaim.expired(nowMs)) {
            val recovered = claimFromHistory(apis, state, startClaim, nowMs, actions)
            if (recovered != null) return recovered
            actions += "开工未确认，状态/出门记录里还没有任务，等待认领"
            return state.copy(nextWakeAtMs = nowMs + 60_000L)
        }

        val pending = state.pending ?: return state
        if (pending.storyId in state.settledStoryIds) {
            return state.copy(
                pending = null,
                recallNotifiedStoryId = if (state.recallNotifiedStoryId == pending.storyId) "" else state.recallNotifiedStoryId,
            )
        }
        return settle(apis, cfg, state, pending, nowMs, actions, activeOnServer = false)
    }

    private fun claimFromHistory(
        apis: PetApis,
        state: PetAccountState,
        claim: PetStartClaim,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState? {
        val page = PetResult.read { apis.story.history(pageSize = 10) }.getOrNull() ?: return null
        val record = page.records.firstOrNull { r ->
            r.kind.tag == claim.kind &&
                (claim.name.isEmpty() || r.title.contains(claim.name) || claim.name.contains(r.title)) &&
                (r.atMs == 0L || kotlin.math.abs(r.atMs - claim.atMs) <= PetRunnerEnv.CLAIM_HISTORY_WINDOW_MS)
        } ?: return null
        var next = state.markMine(record.storyId).copy(startClaim = null)
        val minutes = if (claim.durationSec > 0) ((claim.durationSec + 59) / 60).toInt() else 0
        val (countedState, counted) = next.countTaskOnce(record.storyId, claim.kind, minutes)
        next = countedState
        if (counted) {
            next = next.addEvent(
                PetTimelineEvent(
                    atMs = nowMs,
                    kind = claim.kind,
                    name = claim.name.ifBlank { record.title },
                    seconds = claim.durationSec,
                ),
            )
        }
        val outcome = PetResult.read { apis.story.settlementOutcome(record.storyId, nowMs) }.getOrNull()
        if (outcome != null && !outcome.empty) next = recordOutcome(next, outcome)
        actions += "从出门记录领回开工：${record.storyId.take(24)}「${record.title}」"
        return next.copy(lastTaskEndAtMs = nowMs, nextWakeAtMs = nowMs + 5_000L)
    }

    private fun fillStoryId(status: StoryStatus, pending: PetPendingStory?): StoryStatus {
        if (status.storyId.isNotEmpty() || status.remainingSeconds <= 0 || pending == null) return status
        val compatible = if (status.workingState) pending.kind == "work" else pending.kind != "work"
        if (!compatible) return status
        return status.copy(
            storyId = pending.storyId,
            durationSeconds = if (status.durationSeconds > 0) status.durationSeconds else pending.durationSec,
            startedAt = if (status.startedAt > 0) status.startedAt else pending.dispatchedAtMs / 1000L,
        )
    }

    private fun kindOfStory(status: StoryStatus): String =
        OutingKind.ofStoryId(status.storyId).tag.ifEmpty { if (status.workingState) "work" else "unknown" }

    private fun pendingFromStatus(
        status: StoryStatus,
        kind: String,
        external: Boolean,
        name: String,
        dispatchedAtMs: Long,
        nowMs: Long,
    ): PetPendingStory {
        val start = if (status.startedAt > 0) status.startedAt * 1000L else nowMs - status.elapsedSeconds * 1000L
        return PetPendingStory(
            storyId = status.storyId,
            kind = kind,
            name = name,
            dispatchedAtMs = dispatchedAtMs.takeIf { it > 0 } ?: start,
            expectedEndAtMs = nowMs + status.remainingSeconds * 1000L,
            durationSec = status.durationSeconds,
            external = external,
        )
    }

    private fun confirmHired(
        apis: PetApis,
        state: PetAccountState,
        status: StoryStatus,
        nowMs: Long,
        actions: MutableList<String>,
    ): Pair<PetAccountState, Boolean> {
        if (state.hiredNoticeBinds.values.any { it == status.storyId }) return state to true
        val freshMs = if (status.elapsedSeconds in 0..1800L) 60_000L else 5 * 60_000L
        if (nowMs - state.lastHiredPollAtMs < freshMs) return state to false
        var next = state.copy(lastHiredPollAtMs = nowMs)
        val notices = PetResult.read { apis.friend.hiredNotices() }.getOrNull()
        if (notices == null) {
            actions += "被雇通知读取失败，暂不召回"
            return next to false
        }
        val match = PetHireDetect.match(status, mine = false, notices = notices, binds = next.hiredNoticeBinds, nowMs = nowMs)
        if (match == null) {
            actions += "外部打工 ${status.storyId.take(12)} 待确认（通知 ${notices.size} 条，未匹配）"
            return next to false
        }
        val key = PetHireDetect.noticeKey(match)
        val binds = (next.hiredNoticeBinds + (key to status.storyId))
            .entries.toList().takeLast(100)
            .associate { it.key to it.value }
        next = next.copy(hiredNoticeBinds = binds)
        actions += "确认被雇：${match.employer.ifBlank { "好友" }}（${env.clockText(match.atMillis)}）"
        return next to true
    }

    /**
     * 上一趟任务在两轮之间被手动召回/换掉时，把上一趟时间窗内未认领的雇佣通知绑到旧任务上作废，
     * 防止旧通知落进新开任务的时间窗造成误判（对齐 Autoqqpet RecallGuard.spendNoticesOfPrevious）。
     */
    private fun spendNoticesOfPrevious(
        apis: PetApis,
        state: PetAccountState,
        prev: PetPendingStory,
        nowMs: Long,
    ): PetAccountState {
        if (!prev.external && prev.kind != "work") return state
        val notices = PetResult.read { apis.friend.hiredNotices() }.getOrNull() ?: return state
        val startedAtSec = (prev.dispatchedAtMs / 1000L).coerceAtLeast(0L)
        val prevStatus = StoryStatus(
            storyId = prev.storyId,
            stateCode = if (prev.kind == "work") 1L else 0L,
            remainingSeconds = 0L,
            durationSeconds = prev.durationSec,
            startedAt = startedAtSec,
            recallable = true,
        )
        val spent = PetHireDetect.spendable(prevStatus, notices, state.hiredNoticeBinds, nowMs)
        if (spent.isEmpty()) return state
        val binds = state.hiredNoticeBinds.toMutableMap()
        spent.forEach { binds[PetHireDetect.noticeKey(it)] = prev.storyId }
        return state.copy(
            hiredNoticeBinds = binds.entries.toList().takeLast(100).associate { it.key to it.value },
        )
    }

    private fun adoptExternal(apis: PetApis, status: StoryStatus, nowMs: Long): PetPendingStory {
        val detail = PetResult.read { apis.story.detail(status.storyId) }.getOrNull()
        val resolvedKind = detail?.kind?.tag?.takeIf { it.isNotEmpty() } ?: kindOfStory(status)
        val startMs = (detail?.startSec ?: 0L).takeIf { it > 0 }?.let { it * 1000L } ?: 0L
        return pendingFromStatus(
            status = status,
            kind = resolvedKind,
            external = true,
            name = detail?.title.orEmpty(),
            dispatchedAtMs = startMs,
            nowMs = nowMs,
        )
    }

    private fun learnOutcome(
        state: PetAccountState,
        pending: PetPendingStory,
        outcome: StoryOutcome,
        recalled: Boolean,
        actions: MutableList<String>,
        nowMs: Long,
        learnRewards: Boolean = true,
    ): PetAccountState {
        if (pending.kind !in setOf("work", "study", "adventure")) return state
        val goldRewards = outcome.rewards.filter {
            it.name.contains("金币") || it.name.contains("金")
        }.sumOf { it.amount }
        val gold = if (recalled) outcome.recallGold.takeIf { it > 0 } ?: goldRewards else goldRewards
        val points = outcome.rewards.filter { it.name.contains("工分") || it.name.contains("点") }.sumOf { it.amount }
        val attr = outcome.rewards.filter {
            it.name.contains("力量") || it.name.contains("智力") || it.name.contains("魅力")
        }.sumOf { it.amount }
        val minutes = ((pending.durationSec + 59) / 60).toInt().coerceAtLeast(1)
        var next = state
        when (pending.kind) {
            "adventure" -> {
                if (pending.dispatchedAtMs > 0 && nowMs > pending.dispatchedAtMs) {
                    next = next.noteAdventureTrip(
                        name = pending.name,
                        elapsedMs = nowMs - pending.dispatchedAtMs,
                        completed = !recalled,
                    )
                }
                val (after, capped) = next.noteAdventureResult(minutes, gold, points, nowMs)
                next = after
                if (learnRewards && pending.name.isNotBlank() && (gold > 0 || points > 0)) {
                    next = next.learnReward("adv:${pending.name}", gold, points, 0, nowMs)
                }
                if (capped) {
                    actions += "冒险金币已达日上限（连续 30 趟 0 金币），回滚 0 样本并停止今日冒险学习"
                    next = next.withAlert(
                        id = "adventure_cap",
                        text = "今日冒险金币已达上限（约 ${next.count("adv_gold")}），自动模式暂停冒险",
                        nowMs = nowMs,
                        level = "info",
                    )
                }
            }
            "study" -> if (learnRewards && pending.subEvent > 0) next = next.learnReward("s${pending.subEvent}", gold, points, attr, nowMs)
            "work" -> {
                val full = if (pending.hired) gold else PetOptimalPlanner.fullTierEquivalent(
                    gold = gold,
                    fatigueStart = (state.fatigueMinutes - minutes).coerceAtLeast(0),
                    durMin = minutes,
                )
                val prefix = if (pending.hired) "h" else "w2"
                if (learnRewards && pending.subEvent > 0) next = next.learnReward("$prefix${pending.subEvent}", full, points, attr, nowMs)
                if (learnRewards && pending.careerType > 0 && pending.durationSec > 0) {
                    next = next.learnReward("${prefix}c${pending.careerType}t$minutes", full, points, attr, nowMs)
                }
            }
        }
        return next
    }

    private fun settle(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        pending: PetPendingStory,
        nowMs: Long,
        actions: MutableList<String>,
        activeOnServer: Boolean = true,
    ): PetAccountState {
        var state = stateIn
        if (state.isMine(pending.storyId)) {
            val minutes = ((pending.durationSec + 59) / 60).toInt().coerceAtLeast(0)
            val (next, counted) = state.countTaskOnce(pending.storyId, pending.kind, minutes)
            if (counted) state = next
        }

        var outcome: StoryOutcome? = null
        var writeDesc = "未发结算包（settleClaimOn=false）"
        if (cfg.settleClaimOn) {
            val r = PetResult.write { apis.story.settle(pending.storyId) }
            if (r is PetResult.Rejected) {
                if (!activeOnServer) {
                    actions += "任务已结束或被手动召回（${r.code}），清理在跑状态"
                    val cleared = state.markSettled(pending.storyId)
                        .copy(
                            pending = null,
                            recallNotifiedStoryId = if (state.recallNotifiedStoryId == pending.storyId) "" else state.recallNotifiedStoryId,
                            lastTaskEndAtMs = nowMs,
                            lastAction = "任务已结束/手动召回，已清理在跑状态",
                            nextWakeAtMs = nowMs + PetRunnerEnv.CYCLE_CONTINUE_DELAY_MS,
                        )
                    return cleared
                }
                if (r.code == PetProto.CODE_SETTLE_NOT_READY) {
                    actions += "结算尚未就绪（135004），5 分钟后再试"
                    return state.copy(nextWakeAtMs = nowMs + 5 * 60_000L)
                }
            }
            outcome = r.getOrNull()?.takeIf { !it.empty }
            writeDesc = r.describe()
        }
        if (outcome == null && cfg.settleViewOn) {
            outcome = PetResult.read { apis.story.settlementOutcome(pending.storyId, nowMs) }.getOrNull()
        }
        var next = state.markSettled(pending.storyId).copy(
            pending = null,
            recallNotifiedStoryId = if (state.recallNotifiedStoryId == pending.storyId) "" else state.recallNotifiedStoryId,
        ).bump("recall")
        if (outcome != null && !outcome.empty) {
            next = learnOutcome(next, pending, outcome, recalled = false, actions = actions, nowMs = nowMs, learnRewards = cfg.learnRewardsOn)
            next = recordOutcome(next, outcome)
            actions += "结算 ${pending.storyId.take(24)}：${describeOutcome(outcome)}"
        } else {
            actions += "结算 ${pending.storyId.take(24)}（$writeDesc）"
        }
        return next.copy(lastTaskEndAtMs = nowMs, nextWakeAtMs = nowMs + 5_000L)
    }

    private fun recall(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        pending: PetPendingStory,
        nowMs: Long,
        reason: String,
        actions: MutableList<String>,
    ): PetAccountState {
        var state = stateIn
        if (state.isMine(pending.storyId)) {
            val minutes = ((pending.durationSec + 59) / 60).toInt().coerceAtLeast(0)
            val (next, counted) = state.countTaskOnce(pending.storyId, pending.kind, minutes)
            if (counted) state = next
        }
        val r = PetResult.write { apis.story.recall(pending.storyId) }
        var outcome = r.getOrNull()
        if ((outcome == null || outcome.empty) && cfg.settleViewOn) {
            outcome = PetResult.read { apis.story.settlementOutcome(pending.storyId, nowMs) }.getOrNull()
        }
        var next = state.markSettled(pending.storyId).copy(pending = null).bump("recall")
        if (outcome != null && !outcome.empty) {
            next = learnOutcome(next, pending, outcome, recalled = true, actions = actions, nowMs = nowMs, learnRewards = cfg.learnRewardsOn)
            next = recordOutcome(next, outcome)
            if (PetHireDetect.fromOutcome(outcome)) {
                actions += "结算名确认被雇：${pending.storyId.take(24)}"
            }
        }
        if (next.recallNotifiedStoryId == pending.storyId) next = next.copy(recallNotifiedStoryId = "")
        next = next.withAlert(
            id = "recall",
            text = "已召回 ${pending.name.ifBlank { pending.kindCn }}：$reason",
            nowMs = nowMs,
            incident = pending.storyId,
        )
        actions += "召回 ${pending.storyId.take(24)}（$reason）：${r.describe()}"
        return next.copy(lastTaskEndAtMs = nowMs, nextWakeAtMs = nowMs + PetRunnerEnv.CYCLE_CONTINUE_DELAY_MS)
    }

    fun recordOutcome(state: PetAccountState, outcome: StoryOutcome): PetAccountState {
        val rewards = LinkedHashMap<String, Long>()
        outcome.rewards.forEach {
            if (it.amount != 0L) rewards[it.name] = (rewards[it.name] ?: 0L) + it.amount
        }
        return state.addRewards(rewards).copy(lastOutcome = describeOutcome(outcome))
    }

    fun describeOutcome(outcome: StoryOutcome): String {
        val parts = ArrayList<String>()
        if (outcome.name.isNotBlank()) parts += outcome.name
        if (outcome.title.isNotBlank()) parts += outcome.title
        if (outcome.rewards.isNotEmpty()) parts += outcome.rewards.joinToString(",") { "${it.name}${it.amount}" }
        if (outcome.recallGold > 0) parts += "召回金币${outcome.recallGold}"
        return parts.joinToString(" / ").ifBlank { outcome.notice.ifBlank { "结算完成" } }
    }

    /** 手动立即召回当前进行中任务（对齐 Autoqqpet TaskManager.recall + TaskCommands "recall"）。 */
    fun recallNow(uin: String): Boolean {
        val apis = env.runtime.apis(uin)
        val nowMs = env.clock()
        val cfg = env.store.loadConfig(uin)
        var state = env.store.loadState(uin)
        val status = PetResult.read { apis.story.status() }.getOrNull()
        val targetId = status?.takeIf { it.remainingSeconds > 0 && it.storyId.isNotEmpty() }?.storyId
            ?: state.pending?.storyId.orEmpty()
        if (targetId.isEmpty()) return false

        val r = PetResult.write { apis.story.recall(targetId) }
        var outcome = r.getOrNull()
        val confirmed = if (outcome != null && (!outcome.empty || outcome.recallGold > 0)) {
            true
        } else {
            val after = PetResult.read { apis.story.status() }.getOrNull()
            r.ok && (after == null || after.storyId != targetId || after.remainingSeconds <= 0)
        }
        if (!confirmed) return false

        if ((outcome == null || outcome.empty) && cfg.settleViewOn) {
            outcome = PetResult.read { apis.story.settlementOutcome(targetId, nowMs) }.getOrNull()
        }
        val pending = state.pending?.takeIf { it.storyId == targetId }
        val actions = ArrayList<String>()
        if (outcome != null && !outcome.empty) {
            if (pending != null) {
                state = learnOutcome(state, pending, outcome, recalled = true, actions = actions, nowMs = nowMs, learnRewards = cfg.learnRewardsOn)
            }
            state = recordOutcome(state, outcome)
        }
        val next = state.markSettled(targetId)
            .copy(
                pending = null,
                alerts = state.alerts.filterNot { it.id == "recall" },
                recallNotifiedStoryId = if (state.recallNotifiedStoryId == targetId) "" else state.recallNotifiedStoryId,
                lastTaskEndAtMs = nowMs,
                lastAction = "🔄 已手动召回，重新出发",
                nextWakeAtMs = nowMs + PetRunnerEnv.CYCLE_CONTINUE_DELAY_MS,
            )
            .bump("recall")
        env.store.saveState(uin, next)
        return true
    }
}
