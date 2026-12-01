package io.github.luna.autosinin.protocol.pet.api

import io.github.luna.autosinin.protocol.pet.Attributes
import io.github.luna.autosinin.protocol.pet.DailyExp
import io.github.luna.autosinin.protocol.pet.PKPower
import io.github.luna.autosinin.protocol.pet.PetCommands
import io.github.luna.autosinin.protocol.pet.PetParsers
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.PetProtoCodec
import io.github.luna.autosinin.protocol.pet.PetSessionApi
import io.github.luna.autosinin.protocol.pet.PetValues
import io.github.luna.autosinin.protocol.pet.petPb

/**
 * 数值族（迁移自 `pet/service/ProfileApi.kt`）：
 * 0x96f2 数值/金币（自己与好友同一条）、0x9ad4 战力、0x9b62 三属性、0x9abe 每日经验。
 */
class PetProfileApi(private val session: PetSessionApi) {

    /**
     * 数值 DISPLAY(0x96f2_1)：body f1=petId, f2=0x01 取四维；f2=0x06 取金币。
     * f1 传好友 petId 就是好友的数值；[withGold]=false 时少发一个包。
     */
    fun values(petId: String = session.ensurePetId(), withGold: Boolean = true): PetValues {
        val common = PetParsers.displayRoot(
            session.read(PetCommands.DISPLAY, petPb { str(1, petId); bytes(2, byteArrayOf(0x01)) }),
        )
        val gold = if (withGold) {
            PetParsers.displayRoot(
                session.read(PetCommands.DISPLAY, petPb { str(1, petId); bytes(2, byteArrayOf(0x06)) }),
            )
        } else {
            null
        }
        return PetParsers.values(common, gold)
    }

    /** 好友三属性：同一条 0x96f2，f1=好友 petId。 */
    fun friendValues(friendPetId: String): PetValues = values(friendPetId, withGold = false)

    /** PK_POWER(0x9ad4_1)：body f1=petId,f100=2。 */
    fun pkPower(petId: String = session.ensurePetId()): PKPower =
        PetParsers.pkPower(petId, session.read(PetCommands.PK_POWER, petPb { str(1, petId); num(100, PetProto.OUTDOOR_V) }))

    /** 诊断：旧的 0x976c 原始字段树（f1=好友 UIN）。 */
    fun friendProfileRaw(friendUin: String): ByteArray =
        session.read(PetCommands.FRIEND_PROFILE, PetProtoCodec.fieldString(1, friendUin))

    /** 三属性总量 JOB_TREE(0x9b62_1) `{1:petId, 100:2}`；petId 传好友的就是好友那份。 */
    fun attributes(petId: String = session.ensurePetId()): Attributes? =
        PetParsers.attributes(session.read(PetCommands.JOB_TREE, petPb { str(1, petId); num(100, PetProto.OUTDOOR_V) }))

    /** 每日经验 DAILY_EXP(0x9abe_0) `{1:petId, 2:1}`。 */
    fun dailyExp(petId: String = session.ensurePetId()): DailyExp? =
        PetParsers.dailyExp(session.read(PetCommands.DAILY_EXP, petPb { str(1, petId); num(2, 1) }))
}
