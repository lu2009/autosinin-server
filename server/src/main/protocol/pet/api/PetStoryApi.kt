package io.github.luna.autosinin.protocol.pet.api

import io.github.luna.autosinin.protocol.pet.CareerInfo
import io.github.luna.autosinin.protocol.pet.OutingPage
import io.github.luna.autosinin.protocol.pet.PageRules
import io.github.luna.autosinin.protocol.pet.PetCommands
import io.github.luna.autosinin.protocol.pet.PetParsers
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.PetSessionApi
import io.github.luna.autosinin.protocol.pet.SceneOption
import io.github.luna.autosinin.protocol.pet.Settlement
import io.github.luna.autosinin.protocol.pet.StartedStory
import io.github.luna.autosinin.protocol.pet.StoryDetail
import io.github.luna.autosinin.protocol.pet.StoryOutcome
import io.github.luna.autosinin.protocol.pet.StoryProgress
import io.github.luna.autosinin.protocol.pet.StoryStatus
import io.github.luna.autosinin.protocol.pet.petPb

/**
 * 主任务族（户外故事），迁移自 `pet/service/StoryApi.kt`：
 * 状态/进度/结算展示 + 目录 + 开始/结算/召回/鼓励 + 页面规则与行为上报。
 * 开课/开工/冒险/PK 全走 0x975e；结算与召回都走 0x9760（只差 action）。
 */
class PetStoryApi(private val session: PetSessionApi) {

    /** STORY_STATUS(0x975a_1)：f1=petId, f100=2。 */
    fun status(): StoryStatus = PetParsers.storyStatus(
        session.read(PetCommands.STORY_STATUS, petPb { str(1, session.ensurePetId()); num(100, PetProto.OUTDOOR_V) }),
    )

    /** 进度轮询 STORY_PROGRESS(0x975f_1)：`{1:storyId, 2:petId, 100:2}`。 */
    fun progress(storyId: String): StoryProgress = PetParsers.storyProgress(
        storyId,
        session.read(
            PetCommands.STORY_PROGRESS,
            petPb { str(1, storyId); str(2, session.ensurePetId()); num(100, PetProto.OUTDOOR_V) },
        ),
    )

    /** 结算展示页 SETTLE_VIEW(0x9874_1)：`{1:petId, 2:storyId, 3:结算时间戳ms, 4:2, 100:2}`。 */
    fun settlementView(storyId: String, settledAtMs: Long): Settlement = PetParsers.settlement(
        storyId,
        session.read(
            PetCommands.SETTLE_VIEW,
            petPb {
                str(1, session.ensurePetId()); str(2, storyId); num(3, settledAtMs); num(4, 2); num(100, PetProto.OUTDOOR_V)
            },
        ),
    )

    /** 出门记录 OUTING_HISTORY(0x9876_1)：`{[1:游标 ms], 2:每页条数, 3:petId, 100:2}`。 */
    fun history(pageSize: Int = 20, cursorMs: Long = 0L): OutingPage = PetParsers.outingHistory(
        session.read(
            PetCommands.OUTING_HISTORY,
            petPb {
                if (cursorMs > 0) num(1, cursorMs)
                num(2, pageSize.toLong()); str(3, session.ensurePetId()); num(100, PetProto.OUTDOOR_V)
            },
        ),
    )

    /** 单条详情（0x9874_1，传任意 storyId 都行，进行中/已结束都能读）。 */
    fun detail(storyId: String): StoryDetail = PetParsers.storyDetail(
        storyId,
        session.read(
            PetCommands.SETTLE_VIEW,
            petPb {
                str(1, session.ensurePetId()); str(2, storyId); num(3, System.currentTimeMillis()); num(4, 2)
                num(100, PetProto.OUTDOOR_V)
            },
        ),
    )

    /** 学园阶段 OUTDOOR_OVERVIEW(0x9b60_1)：f1=6100,f2=petId,f100=2 → f4。 */
    fun schoolStage(): Long = PetParsers.schoolStage(
        session.read(
            PetCommands.OUTDOOR_OVERVIEW,
            petPb { num(1, PetProto.SCENE_SCHOOL); str(2, session.ensurePetId()); num(100, PetProto.OUTDOOR_V) },
        ),
    )

    /** 课程目录 SCENE_CATALOG：f1=6100,f2=petId,f3="",f11=阶段,f100=2。 */
    fun courses(stage: Long): List<SceneOption> = PetParsers.sceneOptions(
        session.read(
            PetCommands.SCENE_CATALOG,
            petPb {
                num(1, PetProto.SCENE_SCHOOL); str(2, session.ensurePetId()); str(3, ""); num(11, stage)
                num(100, PetProto.OUTDOOR_V)
            },
        ),
    )

    /** 职业总览：f1=6400。 */
    fun careers(): List<CareerInfo> = PetParsers.careers(
        session.read(
            PetCommands.OUTDOOR_OVERVIEW,
            petPb { num(1, PetProto.SCENE_WORK); str(2, session.ensurePetId()); num(100, PetProto.OUTDOOR_V) },
        ),
    )

    /** 岗位目录：f1=6400,f2=petId,f3=好友petId(可空),f10=职业 type,f100=2。 */
    fun jobs(careerType: Long, hiredPetId: String = "", version: Long = PetProto.OUTDOOR_V): List<SceneOption> =
        PetParsers.sceneOptions(
            session.read(
                PetCommands.SCENE_CATALOG,
                petPb {
                    num(1, PetProto.SCENE_WORK); str(2, session.ensurePetId()); str(3, hiredPetId); num(10, careerType)
                    num(100, version)
                },
            ),
        )

    /** 冒险目录：f1=6700,**f100=3**（给 2 只回 1 条）。 */
    fun adventures(hiredPetId: String = ""): List<SceneOption> = PetParsers.sceneOptions(
        session.read(
            PetCommands.SCENE_CATALOG,
            petPb {
                num(1, PetProto.SCENE_ADVENTURE); str(2, session.ensurePetId()); str(3, hiredPetId)
                num(100, PetProto.ADVENTURE_CATALOG_V)
            },
        ),
    )

    /** 雇佣/PK 对手共用子消息 `f4={1:petId, 2:uin}`。 */
    private fun io.github.luna.autosinin.protocol.pet.PetPbBuilder.partner(hired: Pair<String, String>) =
        msg(4) { str(1, hired.second); str(2, hired.first) }

    /** 开课：f1=6100,f2=petId,f3="",f6=课名,f7=subEvent,f100=2。 */
    fun startSchool(course: SceneOption): StartedStory = PetParsers.startedStory(
        session.write(PetCommands.STORY_START) {
            petPb {
                num(1, PetProto.SCENE_SCHOOL); str(2, session.ensurePetId()); str(3, ""); str(6, course.name)
                num(7, course.subEventType); num(100, PetProto.OUTDOOR_V)
            }
        },
    )

    /** 开工：f1=6400,f2=petId,f3="",[f4=雇佣],f6=岗位名,f7=subEvent,f100=2。 */
    fun startWork(job: SceneOption, hired: Pair<String, String>? = null): StartedStory = PetParsers.startedStory(
        session.write(PetCommands.STORY_START) {
            petPb {
                num(1, PetProto.SCENE_WORK); str(2, session.ensurePetId()); str(3, "")
                if (hired != null) partner(hired)
                str(6, job.name); num(7, job.subEventType); num(100, PetProto.OUTDOOR_V)
            }
        },
    )

    /** 冒险：f1=6700,f2=petId,f3="",[f4=雇佣],f6=名,[f7 仅 >0 时],f100=2。 */
    fun startAdventure(option: SceneOption, hired: Pair<String, String>? = null): StartedStory =
        PetParsers.startedStory(
            session.write(PetCommands.STORY_START) {
                petPb {
                    num(1, PetProto.SCENE_ADVENTURE); str(2, session.ensurePetId()); str(3, "")
                    if (hired != null) partner(hired)
                    str(6, option.name)
                    if (option.subEventType > 0) num(7, option.subEventType)
                    num(100, PetProto.OUTDOOR_V)
                }
            },
        )

    /** PK：f1=6900,f2=petId,f4={1:对手petId,2:对手uin},f6={10:75},f7=6901,f100=2。 */
    fun startPk(oppUin: String, oppPetId: String): StartedStory = PetParsers.startedStory(
        session.write(PetCommands.STORY_START) {
            petPb {
                num(1, PetProto.SCENE_PK); str(2, session.ensurePetId()); partner(oppUin to oppPetId)
                msg(6) { num(10, 75) }; num(7, PetProto.PK_SUB_EVENT); num(100, PetProto.OUTDOOR_V)
            }
        },
    )

    /** 到期领奖 STORY_SETTLE(0x9760_1)：`{1:storyId, 2:1000, 3:petId, 100:2}`。 */
    fun settle(storyId: String): StoryOutcome = PetParsers.storyOutcome(
        session.write(PetCommands.STORY_SETTLE) {
            petPb {
                str(1, storyId); num(2, PetProto.SETTLE_ACTION_CLAIM); str(3, session.ensurePetId())
                num(100, PetProto.OUTDOOR_V)
            }
        },
    )

    /**
     * 召回/提前结束/PK 结算 = 同一条 0x9760_1 换 action=6000：`{1:storyId, 2:6000, 3:petId, 4:3, 100:2}`。
     * f4 必须发 3（发 0 时冒险召回会被 135004 拒）。
     */
    fun recall(storyId: String): StoryOutcome = PetParsers.storyOutcome(
        session.write(PetCommands.STORY_SETTLE) { recallBody(storyId, session.ensurePetId()) },
    )

    /** 结算展示页原始回包 → 结局（PK 输赢、雇佣名、召回金币都在这）。 */
    fun settlementOutcome(storyId: String, settledAtMs: Long): StoryOutcome = PetParsers.storyOutcome(
        session.read(
            PetCommands.SETTLE_VIEW,
            petPb {
                str(1, session.ensurePetId()); str(2, storyId); num(3, settledAtMs); num(4, 2)
                num(100, PetProto.OUTDOOR_V)
            },
        ),
    )

    /** 鼓励 STORY_ENCOURAGE(0x9c44_1)：f1=petId,f2=storyId（仅学工）。 */
    fun encourage(storyId: String): String = PetParsers.describe(
        session.write(PetCommands.STORY_ENCOURAGE) { petPb { str(1, session.ensurePetId()); str(2, storyId) } },
    )

    /** 页面规则 PAGE_RULES(0x96a4_1)：f2=petId,f3=页面,f4=空,f10=0,f99=0。 */
    fun pageRules(page: Long): PageRules = PetParsers.pageRules(
        session.read(
            PetCommands.PAGE_RULES,
            petPb { str(2, session.ensurePetId()); num(3, page); bytes(4, ByteArray(0)); num(10, 0); num(99, 0) },
        ),
    )

    /** 行为上报 REPORT_EVENT(0x96a6_1)：f1=petId(访问好友时为好友 petId),f2=好友uin,f3=path{page,event,sub},f4=空。 */
    fun reportEvent(
        page: Long,
        eventType: Long,
        subEvent: Long,
        friendUin: String = "",
        petId: String = "",
    ): String = PetParsers.describe(
        session.write(PetCommands.REPORT_EVENT) {
            val targetPetId = petId.ifEmpty { session.ensurePetId() }
            petPb {
                str(1, targetPetId); str(2, friendUin)
                msg(3) { num(1, page); num(2, eventType); num(3, subEvent) }
                bytes(4, ByteArray(0))
            }
        },
    )

    companion object {
        /** 召回包体（0x9760_1）：全仓召回都经 [recall] 拼这一份。 */
        internal fun recallBody(storyId: String, petId: String): ByteArray = petPb {
            str(1, storyId); num(2, PetProto.SETTLE_ACTION_RECALL); str(3, petId)
            num(4, PetProto.SETTLE_RECALL_F4); num(100, PetProto.OUTDOOR_V)
        }
    }
}
