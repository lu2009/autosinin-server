package io.github.luna.autosinin.protocol.pet.api

import io.github.luna.autosinin.protocol.pet.BathItem
import io.github.luna.autosinin.protocol.pet.FoodItem
import io.github.luna.autosinin.protocol.pet.PetCommands
import io.github.luna.autosinin.protocol.pet.PetParsers
import io.github.luna.autosinin.protocol.pet.PetProto
import io.github.luna.autosinin.protocol.pet.PetProtoCodec
import io.github.luna.autosinin.protocol.pet.PetSessionApi
import io.github.luna.autosinin.protocol.pet.petPb

/**
 * 照顾/库存族（迁移自 `pet/service/InventoryApi.kt`）：
 * 食物、洗护、商城、喂食、洗澡、签到食物。
 */
class PetCareApi(private val session: PetSessionApi) {

    fun foods(): List<FoodItem> = PetParsers.foods(session.read(PetCommands.FEED_TIMES, ByteArray(0)))

    fun biscuits(): Long = foods().firstOrNull { it.foodId == PetProto.BISCUIT_FOOD_ID }?.balance ?: 0L

    fun bathItems(): List<BathItem> =
        PetParsers.bathItems(session.read(PetCommands.BATH_ITEM_CONFIG, PetProtoCodec.fieldVarint(1, 1)))

    fun bathInventory(): Map<String, Long> =
        PetParsers.bathInventory(session.read(PetCommands.BATH_INVENTORY, PetProtoCodec.fieldVarint(1, 1)))

    fun soap(): Long = bathInventory()[PetProto.SOAP_ITEM_ID] ?: 0L

    /** 喂自己 FEED(0x992d_1)：f4=petId，f11=foodId。回包常为空，成功与否靠前后体力差判。 */
    fun feed(foodId: String = PetProto.BISCUIT_FOOD_ID): String = PetParsers.describe(
        session.write(PetCommands.FEED) { petPb { str(4, session.ensurePetId()); if (foodId.isNotEmpty()) str(11, foodId) } },
    )

    /**
     * 喂好友 FEED(0x992d_1)：`{1:好友uin（串）, 2:零宽占位昵称, 4:好友petId, 5:0, 10:{6:1}, 11:"1"}`。
     * 回包为空 → 调用方用好友体力前后差判生效。
     */
    fun feedFriend(friendUin: String, friendPetId: String, foodId: String = PetProto.BISCUIT_FOOD_ID): String =
        PetParsers.describe(
            session.write(PetCommands.FEED) {
                petPb {
                    str(1, friendUin); str(2, PetProto.ZW_NICK); str(4, friendPetId); num(5, 0)
                    msg(10) { num(6, 1) }; str(11, foodId)
                }
            },
        )

    /** 代喂后的推送 FEED_PUSH(0x99ef_1)：`{1:好友uin串, 2:零宽昵称, 4:1, 5:0, 6:"1"}`。 */
    fun feedPush(friendUin: String): String = PetParsers.describe(
        session.write(PetCommands.FEED_PUSH) {
            petPb { str(1, friendUin); str(2, PetProto.ZW_NICK); num(4, 1); num(5, 0); str(6, "1") }
        },
    )

    /** 买饼干 BUY_FOOD(0x99df_1)：f1=数量；resp f1 余量,f2 金币,f3 买到,f4 花费。 */
    fun buyFood(count: Int): String {
        val root = PetProtoCodec.parseMessage(
            session.write(PetCommands.BUY_FOOD) { PetProtoCodec.fieldVarint(1, count.toLong()) },
        )
        return "balance=${PetProtoCodec.firstVarint(root, 1)} gold=${PetProtoCodec.firstVarint(root, 2)} " +
            "bought=${PetProtoCodec.firstVarint(root, 3)} cost=${PetProtoCodec.firstVarint(root, 4)}"
    }

    /**
     * 洗澡 DO_BATH(0x9bf3_1)。
     * 自身：`{1:自己petId, 2:itemId, 3:数量}`；
     * 好友：`{1:好友petId, 2:itemId, 3:数量, 4:好友uin}`。
     * 回包 {1:清洁,2:心情,3:剩余,…}。
     */
    fun bath(
        itemId: String = PetProto.SOAP_ITEM_ID,
        count: Int = 1,
        friendUin: String = "",
        friendPetId: String = "",
    ): String = bathRaw(itemId, count, friendUin, friendPetId).let { resp ->
        if (resp.isEmpty()) {
            "(空回包)"
        } else {
            PetProtoCodec.parseMessage(resp).let { r ->
                "clean=${PetProtoCodec.firstVarint(r, 1)} mood=${PetProtoCodec.firstVarint(r, 2)} " +
                    "remaining=${PetProtoCodec.firstVarint(r, 3)}"
            }
        }
    }

    /** 同 [bath]，返回原始回包（f1 = 洗后清洁，可省一次复读）。 */
    fun bathRaw(
        itemId: String = PetProto.SOAP_ITEM_ID,
        count: Int = 1,
        friendUin: String = "",
        friendPetId: String = "",
    ): ByteArray {
        return session.write(PetCommands.DO_BATH) {
            val target = if (friendUin.isNotEmpty() && friendPetId.isNotEmpty()) friendPetId else session.ensurePetId()
            petPb {
                str(1, target); str(2, itemId); num(3, count)
                if (friendUin.isNotEmpty()) str(4, friendUin)
            }
        }
    }

    /** 买洗护品 BUY_BATH_ITEM(0x9bd0_0)：成功码 1。 */
    fun buyBathItem(itemId: String, count: Int): String {
        require(count > 0) { "数量必须>0" }
        val resp = session.write(PetCommands.BUY_BATH_ITEM) {
            petPb {
                msg(1) { num(1, 1); num(2, PetProto.MALL_CURRENCY); str(3, session.ensurePetId()) }
                num(2, PetProto.MALL_CURRENCY)
                msg(3) { num(1, PetProto.MALL_CATEGORY_BATH); num(2, itemId.toLongOrNull() ?: 1L); num(3, count) }
                num(4, 21)
            }
        }
        val r = if (resp.isEmpty()) emptyMap() else PetProtoCodec.parseMessage(resp)
        return "result=${PetProtoCodec.firstVarint(r, 1)} order='${PetProtoCodec.firstString(r, 2)}'"
    }

    /**
     * 每日签到领食物 CHECKIN_FOOD(0x9c6d_0) `{1:petId, 100:2}`。
     * @return 领后现有库存（回包 f1）；null = 空回包 = 今天已经领过。
     */
    fun claimCheckinFood(): Long? = PetParsers.checkinStock(
        session.write(PetCommands.CHECKIN_FOOD) { petPb { str(1, session.ensurePetId()); num(100, PetProto.OUTDOOR_V) } },
    )
}
