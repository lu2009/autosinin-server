package io.github.luna.autosinin.protocol.pet

/**
 * 统一错误模型（迁移自原项目 `pet/PetResult.kt`）。业务层只看这个，不再各自 runCatching 后猜异常类型。
 *
 *  - [Ok]：拿到了结果；
 *  - [Rejected]：服务器明确拒绝（正业务码，如 135004/14561/136610）——**不重试**，按业务处理；
 *  - [Transport]：传输层/超时/负码——**可等下一轮再试**；
 *  - [Unverified]：写命令发出去了但回包为空/异常——**绝不重发**，交给状态复查判生效；
 *  - [Skipped]：本地规则没让它发（开关关、每日上限、金币不够）——不是错误。
 */
sealed interface PetResult<out T> {
    data class Ok<T>(val value: T) : PetResult<T>
    data class Rejected(val code: Int, val message: String) : PetResult<Nothing>
    data class Transport(val message: String) : PetResult<Nothing>
    data class Unverified(val message: String) : PetResult<Nothing>
    data class Skipped(val reason: String) : PetResult<Nothing>

    val ok: Boolean get() = this is Ok

    fun getOrNull(): T? = (this as? Ok)?.value

    fun describe(): String = when (this) {
        is Ok -> "成功 " + when (val v = value) {
            is ByteArray -> "len=${v.size}"
            null -> "null"
            else -> v.toString().take(160)
        }
        is Rejected -> "服务器拒绝 code=$code ${message.take(100)}"
        is Transport -> "通信失败 ${message.take(100)}"
        is Unverified -> "已发出但未确认 ${message.take(100)}"
        is Skipped -> "跳过：$reason"
    }

    companion object {
        inline fun <T> read(block: () -> T): PetResult<T> = try {
            Ok(block())
        } catch (e: PetGateway.PetServerError) {
            Rejected(e.code, e.message.orEmpty())
        } catch (e: Throwable) {
            Transport(e.message ?: e.javaClass.simpleName)
        }

        inline fun <T> write(block: () -> T): PetResult<T> = try {
            Ok(block())
        } catch (e: PetGateway.PetServerError) {
            Rejected(e.code, e.message.orEmpty())
        } catch (e: Throwable) {
            Unverified(e.message ?: e.javaClass.simpleName)
        }
    }
}

inline fun <T, R> PetResult<T>.map(f: (T) -> R): PetResult<R> = when (this) {
    is PetResult.Ok -> PetResult.Ok(f(value))
    is PetResult.Rejected -> this
    is PetResult.Transport -> this
    is PetResult.Unverified -> this
    is PetResult.Skipped -> this
}

/** 业务“无事可做”类错误码是否命中（信箱空、已踩过等）。 */
fun PetResult<*>.isBusinessCode(vararg codes: Int): Boolean =
    this is PetResult.Rejected && code in codes
