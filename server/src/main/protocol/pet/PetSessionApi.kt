package io.github.luna.autosinin.protocol.pet

import io.github.luna.autosinin.server.core.ProtoTransport
import java.util.concurrent.ConcurrentHashMap

/**
 * 按 uin 隔离的宠物会话（对应原项目 `pet/service/PetSession.kt`）。
 *
 * 服务端每个账号一个实例，持有：
 *  - 本人 petId / petName（懒加载，被服务器判失效时刷新重试一次）；
 *  - sub 未知命令的“试通缓存”（进程级，重启后重试）。
 *
 * 原实现依赖 QQPetBridge 的宿主进程；这里改为 [PetGateway] + 账号 uin，其余语义不变。
 */
class PetSessionApi(
    val uin: String,
    private val gateway: PetGateway,
    private val log: (String) -> Unit = {},
) {

    @Volatile
    var petId: String = ""
        private set

    @Volatile
    var petName: String = ""
        private set

    fun selfUin(): String = uin

    /** 直发非 OIDB 原始 Protobuf 协议包（供激励视频广告等独立命令使用）。 */
    fun sendRaw(cmd: String, body: ByteArray, trace: String): ProtoTransport.RawResponse =
        gateway.sendRaw(uin, cmd, body, trace)

    /** 用持久化状态里的 petId 预热，省掉每次进程重启后的第一次资料读包。 */
    fun adoptPetId(id: String, name: String = "") {
        if (id.isNotBlank() && petId.isBlank()) {
            petId = id
            petName = name
        }
    }

    /** 读一次本人资料（拿 petId）。账号未开通宠物时返回 null。 */
    fun loadProfile(): OwnPetProfile? {
        val p = PetParsers.ownProfile(gateway.read(uin, PetCommands.OWN_PROFILE, ByteArray(0))) ?: return null
        petId = p.petId
        petName = p.petName
        return p
    }

    fun ensurePetId(): String {
        if (petId.isEmpty()) {
            loadProfile() ?: throw PetGateway.PetNotReady("服务器未返回本人宠物资料或缺 petId（账号可能未开通 QQ 宠物）")
        }
        return petId
    }

    /** 清缓存后重读；失败保持为空，避免旧 petId 继续撞墙。 */
    private fun refreshPetId(): String {
        val old = petId
        petId = ""
        val fresh = runCatching { loadProfile()?.petId.orEmpty() }
            .onFailure { log("uin=$uin petId 刷新失败：${it.message}") }
            .getOrDefault("")
        if (fresh.isNotEmpty() && fresh != old) {
            log("uin=$uin petId 已被服务器判失效（135075），已重新获取，本次写请求带新值重试一次")
        }
        return fresh
    }

    fun read(oidb: PetOidb, body: ByteArray): ByteArray = gateway.read(uin, oidb, body)

    /**
     * 写请求唯一入口：[buildBody] 每次调用现拼（petId 嵌在 body 里）。
     * 被 135075 拒时先刷新 petId，再**用新 petId 现拼一次**重试；刷新失败或 petId 没变则原样抛出。
     */
    fun write(oidb: PetOidb, buildBody: () -> ByteArray): ByteArray = PetIdRefresh.run(
        send = { gateway.writeOnce(uin, oidb, buildBody()) },
        currentPetId = { petId },
        refreshPetId = { refreshPetId() },
    )

    /** sub 未抓到的命令：按 [PetCommands.FLEX_SUBS] 依次试，只有 150（no privilege）才换下一个。 */
    private val learnedSub = ConcurrentHashMap<Int, Int>()

    fun sendFlexible(base: PetOidb, buildBody: () -> ByteArray, write: Boolean): ByteArray {
        if (base.subKnown) return if (write) write(base, buildBody) else read(base, buildBody())
        learnedSub[base.command]?.let { sub ->
            val o = base.withSub(sub)
            return if (write) write(o, buildBody) else read(o, buildBody())
        }
        var last: Throwable? = null
        for (sub in PetCommands.FLEX_SUBS) {
            val o = base.withSub(sub)
            try {
                val r = if (write) write(o, buildBody) else read(o, buildBody())
                learnedSub[base.command] = sub
                log("uin=$uin ${base.name.substringBeforeLast('_')} 的子命令试通：_$sub")
                return r
            } catch (e: PetGateway.PetServerError) {
                if (e.code != PetCommands.CODE_WRONG_SUB) throw e
                last = e
            }
        }
        throw last ?: PetGateway.PetNotReady("${base.name} 所有候选子命令都不通")
    }

    /** 直发完整命令名（WebSSO）。 */
    fun raw(cmd: String, body: ByteArray): ByteArray = gateway.sendRaw(uin, cmd, body)
}


/**
 * 写请求被服务器以 135075（petID 不匹配）拒绝时的自愈策略（纯逻辑，可单测）：
 * 刷新 petId 后**只重试一次**；刷新失败、或新 petId 与旧的一样（说明不是缓存过期）→ 原样抛原错，绝不循环。
 * petId 嵌在包体里，所以 [PetSessionApi.write] 每次调用都必须用当前 petId 现拼包体，重试时自然带上新值。
 */
internal object PetIdRefresh {
    fun <T> run(send: () -> T, currentPetId: () -> String, refreshPetId: () -> String): T {
        try {
            return send()
        } catch (e: PetGateway.PetServerError) {
            if (e.code != PetProto.CODE_PET_ID_MISMATCH) throw e
            val old = currentPetId()
            val fresh = runCatching { refreshPetId() }.getOrDefault("")
            if (fresh.isEmpty() || fresh == old) throw e
            return send()
        }
    }
}
