package com.cdgapp.plexoh

import com.cdgapp.plexoh.data.sniffer.StreamManifestEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamManifestEstimatorTest {

    @Test
    fun estimatesHlsDurationAndBytesFromExtInfAndBandwidth() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:10.0,
            seg0.ts
            #EXTINF:10.0,
            seg1.ts
            #EXTINF:4.2,
            seg2.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        val (duration, bytes) = StreamManifestEstimator.estimateHlsMetadata(
            manifestBody = playlist,
            fallbackBandwidthBps = 4_000_000L
        )
        assertEquals(24L, duration)
        assertEquals((24L * 4_000_000L) / 8L, bytes)
    }

    @Test
    fun estimatesDashDurationAndBytesFromMpdXml() {
        val mpd = """
            <MPD mediaPresentationDuration="PT1M30.5S" minBufferTime="PT2S">
              <Period>
                <AdaptationSet mimeType="video/mp4">
                  <Representation id="1" bandwidth="1500000" height="720"/>
                  <Representation id="2" bandwidth="3200000" height="1080"/>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()

        val (duration, bytes) = StreamManifestEstimator.estimateDashMetadata(mpd)
        assertEquals(91L, duration)
        assertEquals((91L * 3_200_000L) / 8L, bytes)
    }

    @Test
    fun returnsNullsForBlankManifests() {
        val (hlsDur, hlsBytes) = StreamManifestEstimator.estimateHlsMetadata("")
        val (dashDur, dashBytes) = StreamManifestEstimator.estimateDashMetadata("   ")
        assertNull(hlsDur)
        assertNull(hlsBytes)
        assertNull(dashDur)
        assertNull(dashBytes)
    }
}
