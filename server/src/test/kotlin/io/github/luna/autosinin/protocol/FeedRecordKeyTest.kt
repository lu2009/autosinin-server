package io.github.luna.autosinin.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FeedRecordKeyTest {

    @Test
    fun dedupeIgnoresPerRoundTimestamp() {
        val feedKey = "feed-abc123".toByteArray()
        val ctx = "ctx-1".toByteArray()
        val first = sampleRecord(feedKey, 1_700_000_000L, ctx)
        val second = sampleRecord(feedKey, 1_700_000_001L, ctx)

        // 旧逻辑按整段字节比较，跨秒就会被当成两条新动态
        assertFalse(first.contentEquals(second))
        assertEquals(VisitReport.recordKey(first), VisitReport.recordKey(second))
    }

    @Test
    fun differentFeedsKeepDifferentKeys() {
        val first = sampleRecord("feed-a".toByteArray(), 1_700_000_000L, "ctx".toByteArray())
        val second = sampleRecord("feed-b".toByteArray(), 1_700_000_000L, "ctx".toByteArray())
        assertNotEquals(VisitReport.recordKey(first), VisitReport.recordKey(second))
    }

    /** 与 VisitReport.extractRecords() 生成的 record 布局一致：2=feedKey 3=秒级时间戳 4=ctx */
    private fun sampleRecord(feedKey: ByteArray, ts: Long, ctx: ByteArray): ByteArray =
        PbEdit.bytes(2, feedKey) +
            PbEdit.varintField(3, ts) +
            PbEdit.bytes(4, ctx) +
            PbEdit.varintField(5, 3) +
            PbEdit.varintField(6, 3)
}
