package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.PetFatigueText
import io.github.luna.autosinin.protocol.pet.PetGateway
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.PetResult
import io.github.luna.autosinin.protocol.pet.StartedStory
import io.github.luna.autosinin.protocol.pet.api.PetApis

internal data class VerifiedStart(
    val storyId: String,
    val how: String,
    val durationSec: Long = 0L,
    val startSec: Long = 0L,
    val finished: Boolean = false,
)

/** 目录加载、降效复查与开工前置/后置校验辅助器（从 PetScheduleResolver 拆出）。 */
internal class PetScheduleCatalogSupport(
    private val env: PetRunnerEnv,
    private val care: PetCareAndClaims,
) {

    fun verifyStart(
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

    fun maybeUseTaskItem(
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

    fun pageGate(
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
        val schedule = cfg.schedule.sanitizedSchedule()
        val rosterCareers = if (schedule.usable) {
            schedule.steps.filter { it.kind == "work" && it.career > 0L }.map { it.career }.toSet()
        } else emptySet()
        val catalogCfg = if (schedule.usable) {
            cfg.copy(workEnabled = true, studyEnabled = true, adventureEnabled = true)
        } else cfg
        val res = runCatching {
            PetCatalogReader.read(
                apis = apis,
                cfg = catalogCfg,
                stateIn = state,
                nowMs = nowMs,
                zone = env.zone,
                extraFocusCareers = rosterCareers,
                readAdventures = false,
                log = env.log,
            )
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


    fun snapshotOf(catalog: PetCatalog, nowMs: Long): PetCatalogSnapshot = PetCatalogSnapshot(
        atMs = nowMs,
        careers = catalog.careers,
        courses = catalog.courses.map {
            PetCatalogEntry(it.name, it.subEventType, 0, "", petAttrName(it.attr), it.durationMin, it.durationSec, it.fee, it.canDo)
        },
        jobs = catalog.jobs.map {
            PetCatalogEntry(it.name, it.subEventType, it.careerType, it.careerName, "", it.durationMin, it.durationSec, 0, it.canDo)
        },
        adventures = catalog.adventures.map {
            PetCatalogEntry(it.name, it.subEventType, 0, "", petAttrName(it.attr), it.durationMin, it.durationSec, 0, it.canDo)
        },
    )

    fun loadCatalog(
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

    fun capped(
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
