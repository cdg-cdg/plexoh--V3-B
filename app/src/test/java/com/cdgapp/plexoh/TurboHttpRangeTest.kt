package com.cdgapp.plexoh

import com.cdgapp.plexoh.data.engines.TurboHttpDownloader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TurboHttpRangeTest {

    @Test
    fun computeByteWindowsCoversExactTotalAcrossThreadCounts() {
        val sizes = listOf(1024L * 1024L, 12_345_679L, 7L, 50_000_000L)
        val threadCounts = listOf(4, 6, 8)

        sizes.forEach { total ->
            threadCounts.forEach { threads ->
                val windows = TurboHttpDownloader.computeByteWindows(total, threads)
                assertTrue("Windows empty for total=$total, threads=$threads", windows.isNotEmpty())
                assertEquals(0L, windows.first().start)
                assertEquals(total - 1L, windows.last().end)
                for (i in 1 until windows.size) {
                    assertEquals(windows[i - 1].end + 1L, windows[i].start)
                }
                assertEquals(total, windows.sumOf { it.length })
            }
        }
    }

    @Test
    fun computeByteWindowsHandlesEmptyOrInvalidSize() {
        assertTrue(TurboHttpDownloader.computeByteWindows(0L, 6).isEmpty())
        assertTrue(TurboHttpDownloader.computeByteWindows(-500L, 4).isEmpty())
    }
}
