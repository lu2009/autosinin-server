package io.github.luna.autosinin.server.pet

/** 好友互动/PK/代照顾名单过滤（原 FriendPolicy 的白/黑名单口径）。 */
object FriendLists {
    fun allows(uin: String, list: Collection<String>, mode: String): Boolean =
        if (list.isEmpty()) true else if (mode == "wl") uin in list else uin !in list
}
