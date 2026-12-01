package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.PetGateway
import io.github.luna.autosinin.protocol.pet.PetSessionApi
import io.github.luna.autosinin.protocol.pet.api.PetApis
import io.github.luna.autosinin.server.core.ProtoTransport
import io.github.luna.autosinin.server.core.ServerLog
import java.util.concurrent.ConcurrentHashMap

/**
 * 多账号宠物会话容器：按 uin 缓存 [PetApis]（每个会话持有 petId 与 sub 试通缓存），
 * 断线/换号时由调度器调用 [evict] 释放。
 */
class PetRuntime(
    private val transport: ProtoTransport,
    private val gatewayFactory: (String) -> PetGateway = { uin ->
        PetGateway(transport = transport, log = { ServerLog.i("PET_GW", "$uin $it") })
    },
    private val log: (String) -> Unit = { ServerLog.i(TAG, it) },
) {
    private val apis = ConcurrentHashMap<String, PetApis>()

    fun apis(uin: String): PetApis = apis.computeIfAbsent(uin) {
        val session = PetSessionApi(uin, gatewayFactory(uin), log = { line -> log("uin=$uin $line") })
        PetApis(session)
    }

    fun peek(uin: String): PetApis? = apis[uin]

    fun evict(uin: String) {
        apis.remove(uin)
    }

    fun evictAll() {
        apis.clear()
    }

    companion object {
        private const val TAG = "PET_RT"
    }
}
