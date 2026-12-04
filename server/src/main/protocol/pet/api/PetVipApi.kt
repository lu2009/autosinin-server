package io.github.luna.autosinin.protocol.pet.api

import io.github.luna.autosinin.protocol.PbEdit
import io.github.luna.autosinin.protocol.pet.PetCommands
import io.github.luna.autosinin.protocol.pet.PetGateway
import io.github.luna.autosinin.protocol.pet.PetParsers
import io.github.luna.autosinin.protocol.pet.PetProtoCodec
import io.github.luna.autosinin.protocol.pet.PetSessionApi
import io.github.luna.autosinin.protocol.pet.VipGift
import org.json.JSONObject

/**
 * VIP/SVIP 族（迁移自 `pet/service/VipApi.kt`）：
 *  - 0x9bd4 礼包列表（空 body）；
 *  - 领取走 WebSSO `MQUpdateSvc_com_qq_vip.web.OidbSvcTrpcJsapiTcp.0x9377_0`，
 *    原实现依赖宿主 VSNetworkHelper，服务端改由 [PetSessionApi.sendRaw] 直发同一命令。
 *
 * 请求 data：`{SubActId, ActReqData:"{}", ExtInfo:{"0":"1","2":"1"}, ClientPlat:1}`，
 * `WebSsoBody.WebSsoRequestBody` 的 `data` 字段号为 **3**（field 1=version, field 2=type, field 3=data）。
 * 回包 `WebSsoResponseBody` 的 JSON 在 `.4` 里：`{"Code":0,…}` 成功；`{"Code":-4020,"Msg":"中了用户日限制"}` 今天已领。
 */
class PetVipApi(private val session: PetSessionApi) {

    /** 0x9bd4：空 body。回包 `.4.1`=1 可领 / 2 已领。 */
    fun receiveInfo(): VipGift = PetParsers.vipGift(session.read(PetCommands.VIP_RECEIVE, ByteArray(0)))

    /** 领取；返回 WebSSO 回包 `.4` 的 JSON（拿不到时为空串）。 */
    fun claim(subActId: String): String {
        val body = buildClaimBody(subActId)
        val rsp = session.sendRaw(CMD_CLAIM, body, "${session.uin}_pet_vip_claim_${System.currentTimeMillis()}")
        if (rsp.code < 0) {
            throw PetGateway.PetNotReady("$CMD_CLAIM transport error code=${rsp.code}: ${rsp.msg}")
        }
        if (rsp.code > 0) {
            throw PetGateway.PetServerError(rsp.code, "$CMD_CLAIM error: ${rsp.msg}", rsp.bytes)
        }
        return extractClaimJson(rsp.bytes ?: ByteArray(0))
    }

    companion object {
        const val CMD_CLAIM = "MQUpdateSvc_com_qq_vip.web.OidbSvcTrpcJsapiTcp.0x9377_0"

        internal fun buildClaimBody(subActId: String): ByteArray {
            val data = JSONObject().apply {
                put("SubActId", subActId)
                put("ActReqData", "{}")
                put("ExtInfo", JSONObject().apply { put("0", "1"); put("2", "1") })
                put("ClientPlat", 1)
            }.toString()
            return PbEdit.bytes(3, data.toByteArray(Charsets.UTF_8))
        }

        internal fun extractClaimJson(rsp: ByteArray): String {
            if (rsp.isEmpty()) return ""
            val fromField = runCatching { PetProtoCodec.firstString(PetProtoCodec.parseMessage(rsp), 4) }.getOrDefault("")
            if (fromField.isNotBlank()) return fromField
            val text = String(rsp, Charsets.UTF_8)
            val idx = text.indexOf('{')
            return if (idx >= 0) text.substring(idx) else ""
        }
    }
}
