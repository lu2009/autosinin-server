package io.github.luna.autosinin.protocol.pet.api

import org.json.JSONObject

/**
 * 激励视频边界（迁移自 `pet/service/RewardAdApi.kt` 的能力声明部分）。
 *
 * 原实现通过宿主 `VasRewardAdHelper`（`au2.i`）加载/播放广告并上报曝光，这在纯 JVM 服务端没有对应能力：
 * 没有 Activity、没有广告 SDK、也没有真实的播放过程。**伪造曝光上报（background=true）属于作弊**，
 * 本服务端明确不提供。这里只保留：
 *  - [available] 能力探测（恒 false）；
 *  - rewardItem 的纯函数构造（协议字段口径留档，若将来有合规的广告供应链可复用）。
 *
 * 上层据此把“看广告领金币”标记为 skipped，而不是反复失败。
 */
class PetAdRewardApi {

    data class AdResult(
        val ok: Boolean,
        val code: Int,
        val message: String,
    )

    fun available(): Boolean = false

    fun unsupported(): AdResult = AdResult(false, UNSUPPORTED, "服务端无宿主激励视频能力（不伪造曝光）")

    fun watchDailyGift(petId: String): AdResult = unsupported()

    fun watchStoryCoin(petId: String, storyId: String): AdResult = unsupported()

    companion object {
        const val UNSUPPORTED = -2
        const val TYPE_STORY_COIN = 60
        const val TYPE_GIFT_BUNDLE = 61
        const val DAILY_GIFT_ID = "10002"

        /** 每日广告免费福利的 rewardItem（gift_bundle + 固定礼包 10002）。 */
        fun dailyGiftItem(petId: String): String = JSONObject()
            .put("scene", "gift_bundle")
            .put("gift_bundle", JSONObject().put("gift_id", DAILY_GIFT_ID).put("pet_id", petId))
            .toString()

        /** 结算页看视频加金币的 rewardItem。 */
        fun storyCoinItem(petId: String, storyId: String): String =
            JSONObject().put("petId", petId).put("storyId", storyId).toString()
    }
}
