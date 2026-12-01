package io.github.luna.autosinin.protocol.pet.api

import io.github.luna.autosinin.protocol.pet.CoinBag
import io.github.luna.autosinin.protocol.pet.FriendStatus
import io.github.luna.autosinin.protocol.pet.HiredNotice
import io.github.luna.autosinin.protocol.pet.LikeVisitor
import io.github.luna.autosinin.protocol.pet.PetCommands
import io.github.luna.autosinin.protocol.pet.PetParsers
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.PetProtoCodec
import io.github.luna.autosinin.protocol.pet.PetSessionApi
import io.github.luna.autosinin.protocol.pet.SparkEntry
import io.github.luna.autosinin.protocol.pet.petPb

/**
 * 好友族（迁移自 `pet/service/FriendApi.kt`）：
 * 好友池、踩踩、访问、好友状态(能否雇佣)、一键照顾、福袋、取消雇佣、火花/被踩。
 */
class PetFriendApi(private val session: PetSessionApi) {

    /** PK 好友池一项（也是雇佣/互动候选）。 */
    data class Friend(
        val uin: String,
        val petId: String,
        val powerF3: Long,
        val powerF4: Long,
        val nick: String = "",
        val bagId: String = "",
    ) {
        val power: Long get() = if (powerF4 > 0) powerF4 else powerF3
        val displayName: String get() = nick.ifBlank { uin }
    }

    /**
     * 好友池 PK_FRIEND_LIST(0x985d_0)：f2=source(6)，翻页带 f1=cursor。
     * 服务器一页只发 10 人：跟 cursor 翻到 hasMore=0（最多 [maxPages] 页，挡空页与 cursor 不前进）。
     */
    fun pool(source: Int = 6, maxPages: Int = 20): List<Friend> {
        val out = LinkedHashMap<String, Friend>()
        var cursor: PetProtoCodec.WireValue? = null
        var page = 0
        while (page++ < maxPages) {
            val c = cursor
            val body = petPb {
                num(2, source)
                when {
                    c == null -> Unit
                    c.wireType == PetProtoCodec.WIRE_VARINT -> num(1, c.value as Long)
                    else -> bytes(1, c.value as ByteArray)
                }
            }
            val p = runCatching { PetParsers.pkPage(session.read(PetCommands.PK_FRIEND_LIST, body)) }.getOrNull() ?: break
            val before = out.size
            p.items.forEach { out.putIfAbsent(it.uin, Friend(it.uin, it.petId, it.powerF3, it.powerF4, it.nick, it.bagId)) }
            if (p.cursor == null || !p.hasMore || p.cursor == cursor || out.size == before) break
            cursor = p.cursor
        }
        return out.values.toList()
    }

    /** 踩踩 FRIEND_POKE(0x985b_0)：f1=好友uin(varint)。 */
    fun poke(friendUin: String): String = PetParsers.describe(
        session.write(PetCommands.FRIEND_POKE) { PetProtoCodec.fieldVarint(1, friendUin.toLong()) },
    )

    /** 访问好友家 = REPORT_EVENT：f1=好友petId,f2=好友uin,f3=path{1000,100,0}。 */
    fun visit(friendUin: String, friendPetId: String): String = PetParsers.describe(
        session.write(PetCommands.REPORT_EVENT) {
            petPb {
                str(1, friendPetId); str(2, friendUin)
                msg(3) { num(1, PetProto.PAGE_FRIEND_HOME); num(2, 100); num(3, 0) }
                bytes(4, ByteArray(0))
            }
        },
    )

    /**
     * 摸好友 = REPORT_EVENT(0x96a6_1)：f1=好友petId,f2=好友uin,f3=path{1000,300,301}。
     * 回包 `.4.2={1:次数, 2:好友心情增量}`。
     * @return 好友心情增量（读不到回包=0.0）
     */
    fun pat(friendUin: String, friendPetId: String, nowMs: Long = System.currentTimeMillis()): Double =
        PetParsers.patMoodDelta(
            session.write(PetCommands.REPORT_EVENT) {
                petPb {
                    str(1, friendPetId); str(2, friendUin)
                    msg(3) { num(1, 1000); num(2, 300); num(3, 301) }
                    msg(4) {
                        num(6, 1); bytes(9, PAT_META); num(10, nowMs); num(11, 1000)
                        num(12, 0); num(13, 0); num(20, 0); num(21, 0)
                    }
                    bytes(5, ByteArray(0))
                    msg(90) { num(1, 0); bytes(2, PAT_META); num(4, 1); msg(6) { str(1, "ID"); str(2, "22686") } }
                    num(99, 0)
                }
            },
        )

    /**
     * 好友宠物状态 FRIEND_STATUS(0x9875_1)：`{1:好友petId, 2:好友uin, 3:自己petId, 4:1, 100:2}`。
     * 能不能雇直接看它（每日上限/已达上限/在忙文案）。
     */
    fun status(friendUin: String, friendPetId: String): FriendStatus = PetParsers.friendStatus(
        session.read(
            PetCommands.FRIEND_STATUS,
            petPb {
                str(1, friendPetId); str(2, friendUin); str(3, session.ensurePetId()); num(4, 1)
                num(100, PetProto.OUTDOOR_V)
            },
        ),
    )

    /** 原始回包（福袋 id 发现用）。 */
    fun statusRaw(friendUin: String, friendPetId: String): ByteArray = session.read(
        PetCommands.FRIEND_STATUS,
        petPb {
            str(1, friendPetId); str(2, friendUin); str(3, session.ensurePetId()); num(4, 1)
            num(100, PetProto.OUTDOOR_V)
        },
    )

    /** 一键照顾执行 ONE_CLICK_CARE(0x9b80_1)：`{1:好友petId, 2:2, 5:4, 6:3}`，回包 {1:1}=成功。 */
    fun oneClickCare(targetPetId: String, f2: Long = 2, f5: Long = 4, f6: Long = 3): Boolean {
        val r = session.write(PetCommands.ONE_CLICK_CARE) {
            petPb { str(1, targetPetId); num(2, f2); num(5, f5); num(6, f6) }
        }
        return r.isNotEmpty() && PetProtoCodec.firstVarint(PetProtoCodec.parseMessage(r), 1) == 1L
    }

    /** 金币袋列表/前置 COIN_BAG_LIST(0x9d71_0)：`{1:自己petId, 3:袋id}`。 */
    fun coinBagInfo(bagId: String): CoinBag = PetParsers.coinBag(
        bagId,
        session.read(PetCommands.COIN_BAG_LIST, petPb { str(1, session.ensurePetId()); str(3, bagId) }),
    )

    /** 自己名下的福袋 id HOME_EVENTS(0x9acb_0)：`{1:自己petId, 2:11 个 msgTypes 打包}`。 */
    fun ownCoinBagIds(): List<String> = PetParsers.coinBagIds(
        session.read(
            PetCommands.HOME_EVENTS,
            petPb {
                str(1, session.ensurePetId())
                bytes(2, byteArrayOf(0x01, 0x03, 0x04, 0x05, 0x08, 0x09, 0x0b, 0x0f, 0x0a, 0x0e, 0x0d))
            },
        ),
    )

    /** 开/领金币袋 COIN_BAG_OPEN(0x9d70_0)：`{1:自己petId, 2:袋主petId, 3:袋id, 11:2}`。 */
    fun openCoinBag(ownerPetId: String, bagId: String): CoinBag = PetParsers.coinBag(
        bagId,
        session.write(PetCommands.COIN_BAG_OPEN) {
            petPb { str(1, session.ensurePetId()); str(2, ownerPetId); str(3, bagId); num(11, 2) }
        },
    )

    /** 取消雇佣 HIRE_CANCEL(0x9bb3_0)：`{1:自己petId, 2:好友petId}`。 */
    fun cancelHire(friendPetId: String): String = PetParsers.describe(
        session.write(PetCommands.HIRE_CANCEL) { petPb { str(1, session.ensurePetId()); str(2, friendPetId) } },
    )

    /** 火花列表 SPARK_LIST(0x9b87)：sub 与请求体未抓到 → 按 `{1:petId, 100:2}`、sub 0/1 试。 */
    fun sparks(): List<SparkEntry> = PetParsers.sparks(
        session.sendFlexible(
            PetCommands.SPARK_LIST,
            { petPb { str(1, session.ensurePetId()); num(100, PetProto.OUTDOOR_V) } },
            write = false,
        ),
    )

    /**
     * 被踩明细 LIKE_LIST(0x985e_0)：首页空 body，翻页带 `{1: 分页JSON}`，最多 3 页。
     */
    fun likeVisitors(): List<LikeVisitor> {
        val self = session.selfUin()
        val first = session.read(PetCommands.LIKE_LIST, ByteArray(0))
        val todayN = PetParsers.likeTodayCount(first)
        val out = PetParsers.likeVisitors(first, self).toMutableList()
        var cursor = PetParsers.likeNextCursor(first)
        var pages = 1
        while (cursor.isNotEmpty() && out.count { it.today } < todayN && pages < 3) {
            val next = runCatching { session.read(PetCommands.LIKE_LIST, petPb { str(1, cursor) }) }.getOrNull() ?: break
            out += PetParsers.likeVisitors(next, self, todayNOverride = todayN, indexOffset = out.size)
            cursor = PetParsers.likeNextCursor(next)
            pages++
        }
        return out.distinctBy { it.uin }
    }

    /** 通知中心 NOTICE_LIST(0x994a_1)：请求体几乎空。只挑“雇佣了”。 */
    fun hiredNotices(): List<HiredNotice> = PetParsers.hiredNotices(session.read(PetCommands.NOTICE_LIST, ByteArray(0)))

    private companion object {
        /** 摸好友请求里两处重复的路径元数据（抓包原文，恒定值）。 */
        val PAT_META = byteArrayOf(
            0x12, 0x12, 0x0a, 0x05, 0x08, 0x01, 0x10, 0x90.toByte(), 0x4e, 0x12, 0x07,
            0x34, 0x30, 0x30, 0x30, 0x31, 0x32, 0x30, 0x30, 0x02,
        )
    }
}
