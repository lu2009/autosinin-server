package io.github.luna.autosinin.protocol.pet.api

import io.github.luna.autosinin.protocol.pet.DiaryEntry
import io.github.luna.autosinin.protocol.pet.Mail
import io.github.luna.autosinin.protocol.pet.PetCommands
import io.github.luna.autosinin.protocol.pet.PetParsers
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.petPb
import io.github.luna.autosinin.protocol.pet.OwnPetProfile
import io.github.luna.autosinin.protocol.pet.PetSessionApi
import io.github.luna.autosinin.protocol.pet.PetValues

/**
 * 宠物协议门面：按命令族分文件，命令号只在 `PetCommands`，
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
    val rewardAd = PetRewardAdApi(session)
    /** 本人 petId（读过资料后才有）。 */
    val petId: String get() = session.petId

    /** 本人 UIN（用于把自己从好友候选里排除）。 */
    fun selfUin(): String = session.selfUin()

    fun readOwnProfile(): OwnPetProfile? = session.loadProfile()

    fun ensurePetId(): String = session.ensurePetId()

    /** 自己的数值（含金币）。 */
    fun readValues(): PetValues = profile.values()
}

/** 日记族：按月列表（0x9762）与点赞（0x9ba3，已点过服务器静默忽略）。 */
class PetDiaryApi(private val session: PetSessionApi) {

    /** 0x9762：`{1:petId, 3:"YYYY-MM"}`，回包按天给日记 uuid。 */
    fun month(month: String): List<DiaryEntry> = PetParsers.diaryMonth(
        session.read(PetCommands.DIARY_MONTH, petPb { str(1, session.ensurePetId()); str(3, month) }),
    )

    /** 0x9ba3：`{1:petId, 2:日记uuid}`；返回日记的感谢文案（已点过=空串）。 */
    fun like(uuid: String): String = PetParsers.diaryLikeText(
        session.write(PetCommands.DIARY_LIKE) { petPb { str(1, session.ensurePetId()); str(2, uuid) } },
    )
}

/**
 * 宠物信箱族。全族 sub=0（`_1` 一律 150）。
 *  - 0x9c11_0 `{1:petId}` 邮件列表（附件 = 可领）；
 *  - 0x9c19_0 `{1:petId, 100:2}` 一键全部领取；无可领回 136610（调用方当“无事”处理）。
 */
class PetMailApi(private val session: PetSessionApi) {

    fun list(): List<Mail> = PetParsers.mails(session.read(PetCommands.MAIL_LIST, petPb { str(1, session.ensurePetId()) }))

    fun claimableCount(): Long = list().count { it.hasAttachment }.toLong()

    /** 一键领取：返回原始回包（结构未抓到成功样本，只做日志与“非空即领到”参考）。 */
    fun batchClaim(): ByteArray = session.write(PetCommands.MAIL_BATCH_CLAIM) {
        petPb { str(1, session.ensurePetId()); num(100, PetProto.OUTDOOR_V) }
    }
}
