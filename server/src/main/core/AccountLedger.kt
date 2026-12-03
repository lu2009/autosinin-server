package io.github.luna.autosinin.server.core

import io.github.luna.autosinin.qqclient.AndroidAppInfo
import java.time.LocalDate
import java.time.ZoneId

enum class TaskState {
    PENDING,
    DONE,
    FAILED,
    SKIPPED,
}

data class AccountInfo(
    val uin: String,
    val nickname: String = "",
    val enabled: Boolean = true,
    val tasksEnabled: Boolean = true,
    val qqVersion: String = AndroidAppInfo.DEFAULT_QQ_VERSION,
    val updatedAt: Long = System.currentTimeMillis(),
)

data class TicketRecord(
    val uin: String,
    val domain: String,
    val pskey: String,
    val skey: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
)

data class TaskLedgerEntry(
    val uin: String,
    val day: String,
    val taskKey: String,
    val state: TaskState,
    val detail: String = "",
    val attempts: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
)

data class TaskRunRecord(
    val id: Long = 0,
    val uin: String,
    val day: String,
    val taskKey: String,
    val ok: Boolean,
    val pending: Boolean,
    val detail: String,
    val durationMs: Long,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * 多账号每日任务账本与状态存储抽象，替代 Android SharedPreferences。
 */
interface AccountLedger {
    /** 进程重启后仍需保留的小状态（例如定时调度的上次执行时间）。 */
    fun getState(key: String): String?

    fun setState(key: String, value: String)

    fun setTasksEnabled(uin: String, enabled: Boolean): Boolean

    fun setNickname(uin: String, nickname: String): Boolean

    fun upsertAccount(account: AccountInfo)
    fun getAccount(uin: String): AccountInfo?
    fun listAccounts(onlyEnabled: Boolean = false): List<AccountInfo>
    fun deleteAccount(uin: String): Boolean

    fun upsertTicket(ticket: TicketRecord)
    fun listTickets(uin: String): List<TicketRecord>

    fun getTaskEntry(uin: String, day: String, taskKey: String): TaskLedgerEntry?
    fun listDayEntries(uin: String, day: String): List<TaskLedgerEntry>
    fun listDayEntriesForDay(day: String): Map<String, List<TaskLedgerEntry>> =
        listAccounts().associate { it.uin to listDayEntries(it.uin, day) }
    fun recordTaskState(
        uin: String,
        day: String,
        taskKey: String,
        state: TaskState,
        detail: String,
        incrementAttempt: Boolean = true,
    )

    fun appendRun(record: TaskRunRecord)
    fun listRecentRuns(uin: String? = null, limit: Int = 50): List<TaskRunRecord>

    companion object {
        val SHANGHAI_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
        fun todayKey(): String = LocalDate.now(SHANGHAI_ZONE).toString()
    }
}
