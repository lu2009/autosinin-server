package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.PetFatigueText
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.PetResult
import io.github.luna.autosinin.protocol.pet.SceneOption
import io.github.luna.autosinin.protocol.pet.api.PetApis
import java.time.Instant
import java.time.ZoneId

/**
 * 学工/冒险目录读取与 5:00 游戏日缓存（1:1 移植自原项目 `optimizer/CatalogReader.kt`）：
 *  - 静态结构（学院阶段、已解锁职业、各职业岗位条目）按 5:00 游戏日缓存到 [PetAccountState.catalogCache]；
 *  - 常态每轮只现读课程 + 1 个焦点职业（钉住职业 / 缓存里工分最高职业）+ 排班步骤点名职业；
 *  - 岗位 f100=2 返回空时自动用 f100=3 重试一次；
 *  - 单职业读失败时单独回落到该职业的缓存，不连累其他职业；
 *  - 开工被同一拒绝码短时间连拒时，10 分钟内只触发一次全量失效。
 */
internal object PetCatalogReader {

    private const val REJECT_FULL_MS = 10 * 60_000L

    data class ReadResult(
        val catalog: PetCatalog,
        val state: PetAccountState,
        val pay: PetPayMonitor.Assessment,
        val fullRefresh: Boolean,
    )

    /** 游戏日：每天 05:00 刷新。 */
    fun gameDay(nowMs: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(nowMs).atZone(zone).minusHours(5).toLocalDate().toEpochDay()

    /** 开工被拒失效：同拒绝码 10 分钟内只失效一次（gameDay 置 -1 触发下轮全量刷新）。 */
    fun invalidateForReject(cache: PetCatalogCache?, code: Int, nowMs: Long): Pair<PetCatalogCache, Boolean> {
        val cur = cache ?: PetCatalogCache()
        if (code == cur.lastRejectCode && nowMs - cur.lastRejectAtMs < REJECT_FULL_MS) {
            return cur to false
        }
        return cur.copy(gameDay = -1L, lastRejectCode = code, lastRejectAtMs = nowMs) to true
    }

    fun read(
        apis: PetApis,
        cfg: PetPolicyConfig,
        stateIn: PetAccountState,
        nowMs: Long,
        zone: ZoneId,
        extraFocusCareers: Set<Long> = emptySet(),
        forceFull: Boolean = false,
        readAdventures: Boolean = true,
        log: (String, String) -> Unit = { _, _ -> },
    ): ReadResult {
        var state = stateIn
        val today = gameDay(nowMs, zone)
        var cache = state.catalogCache ?: PetCatalogCache()
        var full = forceFull || cache.gameDay != today || cache.careers.isEmpty()

        // 1) 学院阶段与课程
        var stage = cache.stage
        var stageReadOk = true
        if (full || stage < 0L) {
            val stRes = PetResult.read { apis.story.schoolStage() }
            if (stRes is PetResult.Ok) {
                val st = stRes.value
                if (cache.stage >= 0L && st != cache.stage) {
                    log(PetRunnerEnv.TAG, "学院阶段变化 ${cache.stage}→$st，目录全量刷新")
                    full = true
                }
                stage = st
            } else {
                stageReadOk = false
            }
        }
        var coursesReadOk = true
        var updatedCoursesCache = cache.courses
        val rawCourses = if (cfg.studyEnabled) {
            val cr = PetResult.read { apis.story.courses(stage.coerceAtLeast(0L)) }
            if (cr is PetResult.Ok) {
                if (cr.value.isNotEmpty()) {
                    updatedCoursesCache = cr.value.map { toCacheEntry(it) }
                }
                cr.value
            } else {
                coursesReadOk = false
                log(PetRunnerEnv.TAG, "课程目录本轮读失败，沿用上次缓存：${cr.describe()}")
                if (cache.courses.isNotEmpty()) {
                    cache.courses.map { fromCacheEntry(it) }
                } else {
                    state.catalog.courses.map {
                        SceneOption(it.name, it.sub, it.canDo, duration = "${it.durationMin}分钟", reward = "")
                    }
                }
            }
        } else emptyList()
        val courses = rawCourses.map { PetSceneEconomics.parseCourse(it) }

        // 2) 职业列表与焦点岗位读取
        var careersReadOk = true
        val careers: List<PetCareerRef> = if (!full && cache.careers.isNotEmpty()) {
            cache.careers
        } else {
            val cr = PetResult.read { apis.story.careers() }.getOrNull()?.filter { it.unlocked && it.careerType > 0 }
                ?.map { PetCareerRef(it.careerType, it.name) }
            if (cr != null) {
                if (cache.careers.isNotEmpty() && cr.map { it.career }.toSet() != cache.careers.map { it.career }.toSet()) {
                    full = true
                }
                cr
            } else {
                careersReadOk = false
                cache.careers.ifEmpty {
                    cache.jobsByCareer.map { (t, v) -> PetCareerRef(t, v.name) }
                }
            }
        }

        val cachedJobs = cache.jobsByCareer
        val pool: List<PetCareerRef> = if (cfg.preferCareerType > 0L) {
            val pinHit = careers.filter { it.career == cfg.preferCareerType }
            val extras = careers.filter { it.career in extraFocusCareers && it.career != cfg.preferCareerType }
            when {
                pinHit.isEmpty() && extras.isEmpty() && careers.isNotEmpty() -> careers
                pinHit.isEmpty() && extras.isEmpty() -> listOf(
                    PetCareerRef(cfg.preferCareerType, cachedJobs[cfg.preferCareerType]?.name ?: "type=${cfg.preferCareerType}"),
                )
                else -> pinHit + extras
            }
        } else careers

        val focus0: Set<Long> = when {
            full -> pool.map { it.career }.toSet()
            pool.any { cachedJobs[it.career] == null } ->
                pool.filter { cachedJobs[it.career] == null }.map { it.career }.toSet() +
                    setOfNotNull(bestCached(pool, cachedJobs))
            else -> setOfNotNull(bestCached(pool, cachedJobs) ?: pool.firstOrNull()?.career)
        }
        val focus: Set<Long> = if (extraFocusCareers.isEmpty()) focus0
        else focus0 + pool.map { it.career }.filter { it in extraFocusCareers }

        val updatedJobsCache = LinkedHashMap(cachedJobs)
        val rawJobs = ArrayList<Pair<Long, Pair<String, SceneOption>>>()
        if (cfg.workEnabled) {
            for (c in pool) {
                if (c.career !in focus && cachedJobs[c.career] != null) continue
                var r = PetResult.read { apis.story.jobs(c.career, version = PetProto.OUTDOOR_V) }
                if (r is PetResult.Ok && r.value.isEmpty()) {
                    val r3 = PetResult.read { apis.story.jobs(c.career, version = PetProto.ADVENTURE_CATALOG_V) }
                    if (r3 is PetResult.Ok && r3.value.isNotEmpty()) r = r3
                }
                when {
                    r is PetResult.Ok && r.value.isNotEmpty() -> {
                        updatedJobsCache[c.career] = PetCareerJobsCache(c.name, r.value.map { toCacheEntry(it) })
                        r.value.forEach { rawJobs += c.career to (c.name to it) }
                    }
                    r is PetResult.Rejected && (r.code in PetProto.CAREER_GATE_CODES || r.message.contains("未达到该职业参与要求")) -> {
                        log(PetRunnerEnv.TAG, "职业「${c.name}」未达参与要求，跳过")
                    }
                    r !is PetResult.Ok -> {
                        cachedJobs[c.career]?.jobs?.forEach { e ->
                            rawJobs += c.career to (c.name to fromCacheEntry(e))
                        }
                    }
                }
            }
            if (full) {
                for (c in careers) {
                    if (c.career in updatedJobsCache && c.career in focus) continue
                    if (c.career !in focus) {
                        var r = PetResult.read { apis.story.jobs(c.career, version = PetProto.OUTDOOR_V) }
                        if (r is PetResult.Ok && r.value.isEmpty()) {
                            val r3 = PetResult.read { apis.story.jobs(c.career, version = PetProto.ADVENTURE_CATALOG_V) }
                            if (r3 is PetResult.Ok && r3.value.isNotEmpty()) r = r3
                        }
                        if (r is PetResult.Ok && r.value.isNotEmpty()) {
                            updatedJobsCache[c.career] = PetCareerJobsCache(c.name, r.value.map { toCacheEntry(it) })
                        }
                    }
                }
            }
        }

        val jobs = rawJobs.map { (careerType, pair) ->
            val parsed = PetSceneEconomics.parseJob(pair.second, careerType).copy(careerName = pair.first)
            withLearnedJob(parsed, state, cfg.learnRewardsOn)
        }

        // 3) 冒险目录
        val rawAdventures = if (readAdventures && cfg.adventureEnabled) {
            PetResult.read { apis.story.adventures() }.getOrNull().orEmpty()
        } else emptyList()
        val adventures = rawAdventures.map { PetSceneEconomics.parseAdventure(it) }

        // 4) 疲劳文案检测 + PayMonitor 评估
        val newFatigueTexts = state.fatigueTextSubs.toMutableMap()
        (rawCourses + rawJobs.map { it.second.second }).forEach { o ->
            PetFatigueText.detect(o)?.let { txt ->
                if (o.subEventType > 0L) newFatigueTexts.putIfAbsent(o.subEventType, txt)
            }
        }
        val firstRates = state.payFirstRateX100.toMutableMap()
        val basePay = PetPayMonitor.assess(courses, jobs, firstRates)
        val pay = PetPayMonitor.withText(basePay, newFatigueTexts, courses, jobs, state.fatigueMinutes, cfg.payTiredMinutes)

        val fullSucceeded = stageReadOk && (!cfg.studyEnabled || coursesReadOk) && (!cfg.workEnabled || careersReadOk)
        cache = cache.copy(
            gameDay = if (!full || fullSucceeded) today else cache.gameDay,
            stage = stage,
            courses = updatedCoursesCache,
            careers = careers,
            jobsByCareer = updatedJobsCache,
        )
        state = state.copy(
            catalogCache = cache,
            payFirstRateX100 = firstRates,
            fatigueTextSubs = newFatigueTexts,
        )
        return ReadResult(
            catalog = PetCatalog(courses, jobs, adventures, careers),
            state = state,
            pay = pay,
            fullRefresh = full,
        )
    }

    private fun withLearnedJob(j: JobInfo, state: PetAccountState, learnRewardsOn: Boolean): JobInfo {
        if (j.incomeKnown || !learnRewardsOn) return j
        val g = state.learnedGoldDouble("w2c${j.careerType}t${j.durationMin}", minSamples = 1)
            ?: state.learnedGoldDouble("w2${j.subEventType}", minSamples = 1)
            ?: return j
        if (g <= 0.0) return j
        return j.copy(income = g.toInt(), incomeKnown = true, incomeLearned = true)
    }

    private fun bestCached(pool: List<PetCareerRef>, cached: Map<Long, PetCareerJobsCache>): Long? =
        pool.mapNotNull { c ->
            val best = cached[c.career]?.jobs?.filter { it.canDo }
                ?.map { PetSceneEconomics.parseJob(fromCacheEntry(it), c.career) }
                ?.maxOfOrNull { j -> if (j.durationMin > 0) j.points * 60.0 / j.durationMin else 0.0 }
                ?: return@mapNotNull null
            c.career to best
        }.maxByOrNull { it.second }?.first

    private fun toCacheEntry(o: SceneOption): PetCatalogCacheEntry = PetCatalogCacheEntry(
        name = o.name,
        subEventType = o.subEventType,
        canDo = o.canDo,
        cost = o.cost,
        duration = o.duration,
        reward = o.reward,
        unavailableReason = o.unavailableReason,
        extra = o.extra,
        description = o.description,
        wageRange = o.wageRange,
    )

    private fun fromCacheEntry(e: PetCatalogCacheEntry): SceneOption = SceneOption(
        name = e.name,
        subEventType = e.subEventType,
        canDo = e.canDo,
        cost = e.cost,
        duration = e.duration,
        reward = e.reward,
        unavailableReason = e.unavailableReason,
        extra = e.extra,
        description = e.description,
        wageRange = e.wageRange,
    )
}
