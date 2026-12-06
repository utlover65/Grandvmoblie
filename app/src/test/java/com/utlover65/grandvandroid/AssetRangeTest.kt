package com.utlover65.grandvandroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssetRangeTest {
    @Test fun closedRangeUsesInclusiveHttpEnd() {
        assertEquals(10L to 11L, AssetRange.parse("bytes=10-20", 100))
    }

    @Test fun openEndedRangeRunsToFileEnd() {
        assertEquals(90L to 10L, AssetRange.parse("bytes=90-", 100))
    }

    @Test fun suffixRangeSelectsTail() {
        assertEquals(90L to 10L, AssetRange.parse("bytes=-10", 100))
    }

    @Test fun oversizedSuffixIsClampedToWholeFile() {
        assertEquals(0L to 100L, AssetRange.parse("bytes=-1000", 100))
    }

    @Test fun invalidAndMultiRangesAreRejected() {
        listOf("items=1-2", "bytes=100-101", "bytes=4-2", "bytes=-0", "bytes=1-2,4-5", "bytes=abc-def")
            .forEach { assertNull(it, AssetRange.parse(it, 100)) }
    }

    @Test fun emptyFilesDoNotAcceptRanges() {
        assertNull(AssetRange.parse("bytes=0-0", 0))
    }
}
