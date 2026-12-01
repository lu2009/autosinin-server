package io.github.luna.autosinin.protocol.pet.api

import io.github.luna.autosinin.protocol.pet.OwnPetProfile
import io.github.luna.autosinin.protocol.pet.PetSessionApi
import io.github.luna.autosinin.protocol.pet.PetValues

/**
 * 宠物协议门面（迁移自 `pet/QQPetService.kt`）：按命令族分文件，命令号只在 `PetCommands`，
 * 回包解析只在 `PetParsers`。服务端每个 uin 一个实例，由 `PetCycleRunner` 按需创建/复用。
 */
class PetApis(val session: PetSessionApi) {
    val profile = PetProfileApi(session)
    val care = PetCareApi(session)
    val story = PetStoryApi(session)
    val friend = PetFriendApi(session)
    val mail = PetMailApi(session)
    val vip = PetVipApi(session)
    val diary = PetDiaryApi(session)
    val item = PetItemApi(session)

    /** 激励视频在服务端没有宿主播放能力，保留能力探测接口以显式降级。 */
    val ad = PetAdRewardApi()

    /** 本人 petId（读过资料后才有）。 */
    val petId: String get() = session.petId

    /** 本人 UIN（用于把自己从好友候选里排除）。 */
    fun selfUin(): String = session.selfUin()

    fun readOwnProfile(): OwnPetProfile? = session.loadProfile()

    fun ensurePetId(): String = session.ensurePetId()

    /** 自己的数值（含金币）。 */
    fun readValues(): PetValues = profile.values()
}
