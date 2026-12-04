package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.OutingKind
import io.github.luna.autosinin.protocol.pet.PetFatigueText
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

            var matchedClaim: PetStartClaim? = null
            if (!mine) {
                val claim = state.startClaim
                if (claim != null && claim.matches(kind, "", nowMs)) {
                    matchedClaim = claim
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
                    val claim = matchedClaim ?: state.startClaim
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

            val alreadySettled = storyId in state.settledStoryIds
            var hiredConfirmed = false
            if (!mine && !alreadySettled && kind == "work" && status.workingState) {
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

            // —— 天色不对检查（1:1 对齐 WeatherCheckPlan + AutoRunner.weatherRecallClose） ——
            if (cfg.weatherGuard && mine && kind == "adventure" && !pending.weatherCheckDone) {
                if (pending.weatherCheckNextAtMs <= 0L && PetWeatherCheckPlan.shouldAdopt(pending, storyId, status.remainingSeconds)) {
                    pending = pending.copy(weatherCheckNextAtMs = nowMs)
                    state = state.copy(pending = pending)
                }
                if (pending.weatherCheckNextAtMs in 1L..nowMs) {
                    val progress = PetResult.read { apis.story.progress(storyId) }.getOrNull()
                    if (PetWeatherCheckPlan.inconclusive(progress?.lines)) {
                        val nextTryAt = PetWeatherCheckPlan.nextAfterReadFail(pending.weatherReadTries, nowMs)
                        pending = if (nextTryAt == null) {
                            actions += "天色检查连续 ${pending.weatherReadTries + 1} 次未读到进度，本趟不再查"
                            pending.copy(weatherChecked = true, weatherCheckDone = true, weatherCheckNextAtMs = 0L)
                        } else {
                            if (pending.weatherReadTries == 0) actions += "天色检查未读到进度，8 秒后再查"
                            pending.copy(weatherReadTries = pending.weatherReadTries + 1, weatherCheckNextAtMs = nextTryAt)
                        }
                        state = state.copy(pending = pending)
                    } else if (progress?.weatherWarned == true) {
                        val r = PetResult.write { apis.story.recall(storyId) }
                        val o = r.getOrNull()
                        if (!r.ok || o == null) {
                            val nextTryAt = PetWeatherCheckPlan.nextAfterRecallFail(pending.weatherRecallTries, nowMs)
                            pending = if (nextTryAt == null) {
                                actions += "天色不对但召回连败 ${pending.weatherRecallTries + 1} 次，照常跑完"
                                pending.copy(weatherChecked = true, weatherCheckDone = true, weatherCheckNextAtMs = 0L)
                            } else {
                                actions += "天色不对召回未成功（${r.describe()}），8 秒后重试"
                                pending.copy(weatherRecallTries = pending.weatherRecallTries + 1, weatherCheckNextAtMs = nextTryAt)
                            }
                            state = state.copy(pending = pending)
                        } else {
                            val durMin = ((pending.durationSec + 59) / 60).toInt().coerceAtLeast(1)
                            val pts = o.rewards.filter { it.name.contains("工分") }.sumOf { it.amount }
                            var next = state
                            if (o.rewards.isNotEmpty()) {
                                next = recordOutcome(next, o)
                                val rewardMap = o.rewards.filter { it.amount != 0L }.associate { it.name to it.amount }
                                if (rewardMap.isNotEmpty()) next = next.attachLedgerRewards(storyId, rewardMap)
                            }
                            val (afterAdv, capped) = next.noteAdventureResult(durMin, o.gold, pts, nowMs)
                            next = afterAdv
                            if (capped) {
                                actions += "冒险金币已达日上限（连续 30 趟 0 金币），停止今日冒险学习"
                                next = next.withAlert("adventure_cap", "今日冒险金币已达上限（约 ${next.count("adv_gold")}），自动模式暂停冒险", nowMs, level = "info")
                            }
                            if (pending.dispatchedAtMs > 0L && nowMs > pending.dispatchedAtMs) {
                                next = next.noteAdventureTrip(pending.name, nowMs - pending.dispatchedAtMs, completed = false)
                            }
                            next = next.markSettled(storyId).bump("recall").copy(
                                pending = null,
                                lastTaskEndAtMs = nowMs,
                                lastAction = "天色不对已召回「${pending.name}」",
                                nextWakeAtMs = PetTaskGapWake.atMillis(nowMs, cfg.taskGapSeconds) ?: (nowMs + 6_000L),
                            )
                            actions += if (o.gold > 0) "天色不对已召回（带回 ${o.gold} 金币）" else "天色不对已召回，准备重开"
                            return next
                        }
                    } else {
                        pending = pending.copy(weatherChecked = true, weatherCheckDone = true, weatherCheckNextAtMs = 0L)
                        state = state.copy(pending = pending)
                    }
                }
            }

            // —— 被雇提醒（自动召回关闭 + 被雇提醒开启 + 进度到 71%，对齐 RecallGuard.remind） ——
            val externalSource = !mine && !alreadySettled && status.workingState && (hiredConfirmed || cfg.recallExternalOn)
            if (externalSource && !cfg.recallEnabled && cfg.hireAlertOn && status.progress >= cfg.recallAtProgress) {
                val pct = (status.progress * 100).toInt()
                val text = if (hiredConfirmed) {
                    "宠物被好友雇去打工，进度 $pct% 已进入高分成区间，可前往 QQ 点召回（剩约 ${status.remainingSeconds / 60} 分钟）"
                } else {
                    "宠物在外打工（非本模块发起），进度 $pct% 已达召回区间，可前往 QQ 点召回（剩约 ${status.remainingSeconds / 60} 分钟）"
                }
                if (state.recallNotifiedStoryId != storyId) {
                    state = state.copy(recallNotifiedStoryId = storyId).withAlert("recall", text, nowMs, incident = storyId)
                    actions += text
                }
            } else if (!externalSource && state.recallNotifiedStoryId == storyId) {
                state = state.copy(recallNotifiedStoryId = "").clearAlert("recall")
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
            if (reason != null && kind != "pk" && !alreadySettled) {
                return recall(apis, cfg, state, pending, nowMs, reason, actions, elapsedSec = status.elapsedSeconds)
            }

            // —— 精确唤醒聚合（对齐 AutoRunner.busy：到期/5min复查、天色、鼓励20s、被雇71%点） ——
            val expectedEnd = PetTaskClock.endAt(status.startedAt, status.durationSeconds, nowMs, status.remainingSeconds)
            val bufferMs = if (kind == "adventure") 3_000L else cfg.settleGraceSeconds * 1000L
            val baseWaitMs = if (status.remainingSeconds > 300L) 300_000L else status.remainingSeconds * 1000L + bufferMs
            val weatherWaitMs = if (cfg.weatherGuard && mine && kind == "adventure" && !pending.weatherCheckDone && pending.weatherCheckNextAtMs > 0L) {
                (pending.weatherCheckNextAtMs - nowMs).coerceAtLeast(1_000L)
            } else Long.MAX_VALUE
            val encNextAt = if (mine && kind != "adventure") {
                EncouragePlan.nextAt(pending.encourageTarget, pending.encourageDone, pending.lastEncourageAtMs)
            } else Long.MAX_VALUE
            val encWaitMs = if (encNextAt == Long.MAX_VALUE) Long.MAX_VALUE else (encNextAt - nowMs).coerceAtLeast(1_000L)
            val recallWaitMs = if (externalSource && cfg.recallEnabled && cfg.recallMode != "immediate" &&
                cfg.recallAtProgress > 0.0 && status.durationSeconds > 0L
            ) {
                val toSplit = (status.durationSeconds * cfg.recallAtProgress - status.elapsedSeconds).coerceAtLeast(1.0)
                toSplit.toLong() * 1000L + 5_000L
            } else Long.MAX_VALUE
            val armInMs = minOf(baseWaitMs, weatherWaitMs, encWaitMs, recallWaitMs)
            return state.copy(
                pending = pending.copy(
                    expectedEndAtMs = expectedEnd,
                    durationSec = status.durationSeconds.takeIf { it > 0 } ?: pending.durationSec,
                ),
                nextWakeAtMs = nowMs + armInMs,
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

    /**
     * 出门记录对账（1:1 移植自 AutoRunner.syncHistoryIfStale）：
     * 每 30 分钟读一页 0x9876，把今日已结束、尚未进台账的记录（含手动/被雇任务）按 0x9874 详情补进台账，
     * 并校验 `d.kind == rec.kind` 防服务端详情串条。
     */
    fun syncHistoryIfStale(
        apis: PetApis,
        stateIn: PetAccountState,
        nowMs: Long,
        actions: MutableList<String>,
    ): PetAccountState {
        if (stateIn.lastHistorySyncAtMs > 0L && nowMs - stateIn.lastHistorySyncAtMs < 30 * 60_000L) return stateIn
        var state = stateIn.copy(lastHistorySyncAtMs = nowMs)
        val page = PetResult.read { apis.story.history() }.getOrNull() ?: return state
        val today = java.time.Instant.ofEpochMilli(nowMs).atZone(env.zone).toLocalDate()
        val runningId = state.pending?.storyId.orEmpty()
        var added = 0
        var reads = 0
        for (rec in page.records) {
            if (rec.atMs <= 0L) continue
            val recDay = java.time.Instant.ofEpochMilli(rec.atMs).atZone(env.zone).toLocalDate()
            if (recDay != today) continue
            val tag = rec.kind.tag.takeIf { it == "study" || it == "work" || it == "adventure" } ?: continue
            if (rec.storyId == runningId || state.isMine(rec.storyId) || state.inLedger(rec.storyId)) continue
            if (reads++ >= 6) break
            val d = PetResult.read { apis.story.detail(rec.storyId) }.getOrNull() ?: continue
            if (d.startSec <= 0L) continue
            if (d.kind != rec.kind) continue
            val sec = maxOf(d.courseMinutes * 60L, d.beats.maxOfOrNull { it.second } ?: 0L)
            val startMs = d.startSec * 1000L
            if (startMs + sec * 1000L > nowMs) continue
            state = state.upsertLedgerRow(rec.storyId, tag, startMs, sec, reconciled = true)
                .addEvent(PetTimelineEvent(startMs, tag, rec.title.ifEmpty { d.title }, sec, note = "对账补记"))
            added++
        }
        if (added > 0) actions += "出门记录对账：补记今日已结束 $added 条"
        return state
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
        val intent = next.unconfirmedIntent
        val startMs = record.atMs.takeIf { it > 0L } ?: claim.atMs
        val intentStep = if (intent != null && intent.kind == claim.kind &&
            startMs >= intent.sentAtMs - 120_000L && startMs <= intent.sentAtMs + 15 * 60_000L
        ) intent.stepId else ""
        if (!next.inLedger(record.storyId) && startMs > 0L) {
            next = next.upsertLedgerRow(record.storyId, claim.kind, startMs, claim.durationSec, stepId = intentStep)
        } else if (intentStep.isNotEmpty()) {
            next = next.retagLedgerStep(record.storyId, intentStep)
        }
        if (intent != null && intent.kind == claim.kind) {
            next = next.copy(unconfirmedIntent = null)
        }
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
        if (outcome != null && !outcome.empty) {
            next = recordOutcome(next, outcome)
            val rewardMap = outcome.rewards.filter { it.amount != 0L }.associate { it.name to it.amount }
            if (rewardMap.isNotEmpty()) next = next.attachLedgerRewards(record.storyId, rewardMap)
        }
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
            stateCode = if (prev.kind == "work") StoryStatus.WORKING_STATE else 0L,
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
            "study" -> if (!recalled && learnRewards && pending.subEvent > 0) {
                next = next.learnReward("s${pending.subEvent}", gold, points, attr, nowMs)
            }
            "work" -> if (!recalled && !outcome.hiredSide) {
                val isEmployer = outcome.employerSide || pending.employerSide
                val full = if (isEmployer) gold else PetOptimalPlanner.fullTierEquivalent(
                    gold = gold,
                    fatigueStart = (state.fatigueMinutes - minutes).coerceAtLeast(0),
                    durMin = minutes,
                )
                val prefix = if (isEmployer) "h" else "w2"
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
                // 对齐 AutoRunner.settlePhase：服务器明确拒绝 = 未结算成功，绝不再读 0x9874 防止捞出幻影奖励
                actions += "结算被拒 code=${r.code} ${r.message.take(60)}（不读明细、不记实收）"
                var cleared = state
                if (pending.kind == "adventure" && pending.dispatchedAtMs > 0L && nowMs > pending.dispatchedAtMs) {
                    cleared = cleared.noteAdventureTrip(pending.name, nowMs - pending.dispatchedAtMs, completed = false)
                }
                cleared = cleared.markLedgerRejected(pending.storyId)
                val wakeAt = PetTaskGapWake.atMillis(nowMs, cfg.taskGapSeconds) ?: (nowMs + PetRunnerEnv.CYCLE_CONTINUE_DELAY_MS)
                return cleared.markSettled(pending.storyId).copy(
                    pending = null,
                    recallNotifiedStoryId = if (state.recallNotifiedStoryId == pending.storyId) "" else state.recallNotifiedStoryId,
                    lastTaskEndAtMs = nowMs,
                    lastAction = "结算被拒（code=${r.code}），已清理在跑状态",
                    nextWakeAtMs = wakeAt,
                )
            }
            outcome = r.getOrNull()?.takeIf { !it.empty }
            writeDesc = r.describe()
        }
        if (outcome == null && cfg.settleViewOn) {
            outcome = PetResult.read { apis.story.settlementOutcome(pending.storyId, nowMs) }.getOrNull()
        }
        val todayStartMs = java.time.Instant.ofEpochMilli(nowMs).atZone(env.zone).toLocalDate()
            .atStartOfDay(env.zone).toInstant().toEpochMilli()
        val stale = pending.external && pending.dispatchedAtMs > 0L && pending.durationSec > 0L &&
            (pending.dispatchedAtMs + pending.durationSec * 1000L) < todayStartMs
        var next = state.markSettled(pending.storyId).copy(
            pending = null,
            recallNotifiedStoryId = if (state.recallNotifiedStoryId == pending.storyId) "" else state.recallNotifiedStoryId,
        )
        if (!stale) {
            val intent = next.unconfirmedIntent
            val startMs = pending.dispatchedAtMs
            val intentStep = if (intent != null && intent.kind == pending.kind &&
                startMs >= intent.sentAtMs - 120_000L && startMs <= intent.sentAtMs + 15 * 60_000L
            ) intent.stepId else ""
            val actualSec = if (startMs > 0L && nowMs > startMs && startMs + pending.durationSec * 1000L > nowMs) {
                ((nowMs - startMs) / 1000L).coerceIn(0L, pending.durationSec)
            } else {
                pending.durationSec
            }
            if (!next.inLedger(pending.storyId) && startMs > 0L && actualSec > 0L) {
                next = next.upsertLedgerRow(pending.storyId, pending.kind, startMs, actualSec, stepId = intentStep)
            } else {
                if (next.inLedger(pending.storyId) && actualSec != pending.durationSec) {
                    next = next.updateLedgerDuration(pending.storyId, actualSec)
                }
                if (intentStep.isNotEmpty()) {
                    next = next.retagLedgerStep(pending.storyId, intentStep)
                }
            }
            if (intent != null && intent.kind == pending.kind) {
                next = next.copy(unconfirmedIntent = null)
            }
        }
        if (outcome?.hiredSide == true) {
            next = next.bump("hired_settled")
        }
        outcome?.let { o ->
            PetFatigueText.detect(o.notice, o.title)?.let { txt ->
                if (pending.subEvent > 0L) {
                    next = next.copy(fatigueTextSubs = next.fatigueTextSubs + (pending.subEvent to txt))
                }
            }
        }
        if (!stale && outcome != null && !outcome.empty) {
            next = learnOutcome(next, pending, outcome, recalled = false, actions = actions, nowMs = nowMs, learnRewards = cfg.learnRewardsOn)
            next = recordOutcome(next, outcome)
            val rewardMap = outcome.rewards.filter { it.amount != 0L }.associate { it.name to it.amount }
            if (rewardMap.isNotEmpty()) next = next.attachLedgerRewards(pending.storyId, rewardMap)
            if (pending.expectedGain > 0) {
                val actual = when (pending.kind) {
                    "work" -> outcome.rewards.filter { it.name.contains("工分") || it.name.contains("点") }.sumOf { it.amount }.toInt()
                    "study" -> outcome.rewards.filter { it.name.contains("力量") || it.name.contains("智力") || it.name.contains("魅力") }.sumOf { it.amount }.toInt()
                    else -> 0
                }
                PetPayMonitor.settlementDrop(pending.kind, pending.expectedGain, actual)?.let { dropMsg ->
                    actions += "档位 #${pending.subEvent} $dropMsg"
                }
            }
            actions += "结算 ${pending.storyId.take(24)}：${describeOutcome(outcome)}"
        } else if (stale) {
            actions += "旧任务 ${pending.storyId.take(24)} 在今日 0 点前已结束，跳过记入今日统计"
        } else {
            actions += "结算 ${pending.storyId.take(24)}（$writeDesc）"
        }
        if (cfg.adCoinOn && !stale && pending.kind == "work") {
            val petId = runCatching { apis.ensurePetId() }.getOrDefault(next.petId)
            if (petId.isNotEmpty()) {
                val adRes = apis.rewardAd.watchStoryCoin(petId, pending.storyId)
                if (adRes.ok) {
                    next = next.bump("ad_coin")
                    actions += "结算广告金币已领"
                } else {
                    env.log(PetRunnerEnv.TAG, "uin=${apis.session.uin} 结算广告(${pending.storyId})：${adRes.message}")
                }
            }
        }
        val wakeAt = PetTaskGapWake.atMillis(nowMs, cfg.taskGapSeconds) ?: (nowMs + 5_000L)
        return next.copy(lastTaskEndAtMs = nowMs, nextWakeAtMs = wakeAt)
    }

    private fun recall(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        pending: PetPendingStory,
        nowMs: Long,
        reason: String,
        actions: MutableList<String>,
        elapsedSec: Long = -1L,
    ): PetAccountState {
        var state = stateIn
        if (state.isMine(pending.storyId)) {
            val minutes = ((pending.durationSec + 59) / 60).toInt().coerceAtLeast(0)
            val (next, counted) = state.countTaskOnce(pending.storyId, pending.kind, minutes)
            if (counted) state = next
        }
        val r = PetResult.write { apis.story.recall(pending.storyId) }
        var outcome = r.getOrNull()
        val confirmed = if (outcome != null && (outcome.recallGold > 0 || outcome.partial || !outcome.empty)) {
            true
        } else {
            val after = PetResult.read { apis.story.status() }.getOrNull()
            r.ok && (after == null || after.storyId != pending.storyId || after.remainingSeconds <= 0)
        }
        if (confirmed && (outcome == null || outcome.empty) && cfg.settleViewOn) {
            outcome = PetResult.read { apis.story.settlementOutcome(pending.storyId, nowMs) }.getOrNull()
        }
        // 无论成败均 markSettled 防止对同一 storyId 死循环，但仅确认生效时清 pending 与记 recall_gold（对齐 RecallGuard.handle）
        var next = state.markSettled(pending.storyId)
        if (confirmed) {
            // 召回按实际已进行秒数写入或修正台账时长（对齐原项目 TodayTally / AutoRunner.kt L263）
            val actualRecallSec = when {
                elapsedSec >= 0L -> elapsedSec
                pending.dispatchedAtMs > 0L && nowMs > pending.dispatchedAtMs ->
                    ((nowMs - pending.dispatchedAtMs) / 1000L).coerceIn(0L, pending.durationSec.coerceAtLeast(0L))
                else -> -1L
            }
            if (actualRecallSec >= 0L) {
                if (next.inLedger(pending.storyId)) {
                    next = next.updateLedgerDuration(pending.storyId, actualRecallSec)
                } else if (actualRecallSec > 0L) {
                    next = next.upsertLedgerRow(pending.storyId, pending.kind, pending.dispatchedAtMs, actualRecallSec, stepId = pending.stepId)
                }
            }
            next = next.copy(pending = null).bump("recall").clearAlert("recall")
            val recallGold = outcome?.gold ?: 0L
            if (recallGold > 0L) next = next.bump("recall_gold", recallGold.toInt())
            if (outcome != null && !outcome.empty) {
                next = learnOutcome(next, pending, outcome, recalled = true, actions = actions, nowMs = nowMs, learnRewards = cfg.learnRewardsOn)
                next = recordOutcome(next, outcome)
                val rewardMap = outcome.rewards.filter { it.amount != 0L }.associate { it.name to it.amount }
                if (rewardMap.isNotEmpty()) next = next.attachLedgerRewards(pending.storyId, rewardMap)
                if (PetHireDetect.fromOutcome(outcome)) {
                    actions += "结算名确认被雇：${pending.storyId.take(24)}"
                }
            }
            if (next.recallNotifiedStoryId == pending.storyId) next = next.copy(recallNotifiedStoryId = "")
            actions += "召回 ${pending.storyId.take(24)}（$reason）：到账 ${outcome?.gold ?: "?"} 金币"
            val wakeAt = PetTaskGapWake.atMillis(nowMs, cfg.taskGapSeconds) ?: (nowMs + 6_000L)
            return next.copy(lastTaskEndAtMs = nowMs, nextWakeAtMs = wakeAt)
        }
        actions += "召回未确认生效（${r.describe()}），不再重试 ${pending.storyId.take(24)}"
        return next.copy(nextWakeAtMs = nowMs + 6_000L)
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
            val rewardMap = outcome.rewards.filter { it.amount != 0L }.associate { it.name to it.amount }
            if (rewardMap.isNotEmpty()) state = state.attachLedgerRewards(targetId, rewardMap)
        }
        val recallGold = outcome?.gold ?: 0L
        var next = state.markSettled(targetId)
            .copy(
                pending = null,
                alerts = state.alerts.filterNot { it.id == "recall" },
                recallNotifiedStoryId = if (state.recallNotifiedStoryId == targetId) "" else state.recallNotifiedStoryId,
                lastTaskEndAtMs = nowMs,
                lastAction = "🔄 已手动召回，重新出发",
                nextWakeAtMs = nowMs + PetRunnerEnv.CYCLE_CONTINUE_DELAY_MS,
            )
            .bump("recall")
        if (recallGold > 0L) next = next.bump("recall_gold", recallGold.toInt())
        env.store.saveState(uin, next)
        return true
    }
}
