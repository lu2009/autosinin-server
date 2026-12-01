package io.github.luna.autosinin.server.pet

import io.github.luna.autosinin.protocol.pet.Attr

/** 均衡学习轮转（原 `optimizer/StudyRotation.kt`）：力量→智力→魅力，指针跨天保留。 */
object StudyRotation {
    val ORDER: List<Attr> = listOf(Attr.STRENGTH, Attr.INTEL, Attr.CHARM)

    fun attrAt(index: Int): Attr = ORDER[((index % ORDER.size) + ORDER.size) % ORDER.size]

    fun orderFrom(index: Int): List<Attr> = ORDER.indices.map { attrAt(index + it) }

    fun resolve(index: Int, available: Set<Attr>): Attr =
        orderFrom(index).firstOrNull { it in available } ?: attrAt(index)

    fun indexAfter(index: Int, used: Attr): Int =
        if (used in ORDER) (ORDER.indexOf(used) + 1) % ORDER.size else index
}
