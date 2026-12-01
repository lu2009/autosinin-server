package io.github.luna.autosinin.protocol.pet.api

import io.github.luna.autosinin.protocol.pet.Mail
import io.github.luna.autosinin.protocol.pet.PetCommands
import io.github.luna.autosinin.protocol.pet.PetParsers
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.PetSessionApi
import io.github.luna.autosinin.protocol.pet.petPb

/**
 * 宠物信箱族（迁移自 `pet/service/MailApi.kt`）。全族 sub=0（`_1` 一律 150）。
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
