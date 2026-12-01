package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.HiredNotice
import io.github.luna.autosinin.protocol.pet.StoryOutcome
import io.github.luna.autosinin.protocol.pet.StoryStatus

/**
 * “我是不是被好友雇走了”的判定（移植自原项目 `pet/HireDetect.kt`，纯函数）。
 *
 * 被雇时我方不发包，0x975a 里是 `state=51`、storyId 前缀仍是 6400；自己开的打工同样是 51。
 * 确认只能靠：
 *  1. 0x994a 通知里有一条落在任务时间窗内的“雇佣了”；
 *  2. 结算/召回回包的故事名带“（被雇佣）”。
 *
 * 通知必须与任务绑定：一条通知一生只认一份工，防止上一份工的通知落进下一份工窗口。
 */
object PetHireDetect {

    /** 通知允许早于任务开始的余量（服务端先写任务后发通知，或时钟偏差）。 */
    private const val SLACK_MS = 3 * 60_000L

    fun noticeKey(n: HiredNotice): String = "${n.atMillis}:${n.scene}:${n.employer}"

    private fun windowMs(st: StoryStatus, nowMs: Long): LongRange {
        val start = if (st.startedAt > 0) st.startedAt * 1000 else nowMs - st.elapsedSeconds * 1000
        val end = start + (if (st.durationSeconds > 0) st.durationSeconds else 4 * 3600L) * 1000
        return (start - SLACK_MS)..end
    }

    fun matchesWindow(st: StoryStatus, n: HiredNotice, nowMs: Long): Boolean = n.atMillis in windowMs(st, nowMs)

    /**
     * 为 [st] 找一条能确认被雇的通知：时间窗内，且没被绑给别的任务。
     * @param mine 是否本模块开的（本地开工台账）
     */
    fun match(
        st: StoryStatus,
        mine: Boolean,
        notices: List<HiredNotice>,
        binds: Map<String, String>,
        nowMs: Long,
    ): HiredNotice? {
        if (mine || !st.workingState || st.remainingSeconds <= 0) return null
        return notices.firstOrNull { n ->
            matchesWindow(st, n, nowMs) && (binds[noticeKey(n)].let { it == null || it == st.storyId })
        }
    }

    /** 上一份工窗口内、还没被任何任务认领的通知：切换任务时把它们绑给上一份工作废。 */
    fun spendable(
        prev: StoryStatus,
        notices: List<HiredNotice>,
        binds: Map<String, String>,
        nowMs: Long,
    ): List<HiredNotice> = notices.filter { n ->
        binds[noticeKey(n)] == null && matchesWindow(prev, n, nowMs)
    }

    /** 结算名带“被雇佣”（弱匹配，防改版改字）。 */
    fun fromOutcome(o: StoryOutcome): Boolean = o.hiredSide
}
