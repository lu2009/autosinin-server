package io.github.luna.autosinin.protocol.pet.api

import io.github.luna.autosinin.protocol.pet.DiaryEntry
import io.github.luna.autosinin.protocol.pet.PetCommands
import io.github.luna.autosinin.protocol.pet.PetParsers
import io.github.luna.autosinin.protocol.pet.PetSessionApi
import io.github.luna.autosinin.protocol.pet.petPb

/** 日记族（迁移自 `pet/service/DiaryApi.kt`）：按月列表（0x9762）与点赞（0x9ba3，已点过服务器静默忽略）。 */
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
