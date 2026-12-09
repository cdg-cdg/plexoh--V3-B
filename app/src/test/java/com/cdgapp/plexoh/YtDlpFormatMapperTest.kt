package com.cdgapp.plexoh

import com.cdgapp.plexoh.data.engines.ytdlp.YtDlpFormatMapper
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class YtDlpFormatMapperTest {

    @Test
    fun extractsAndSortsAvailableVideoHeights() {
        val info = JSONObject()
            .put("formats", JSONArray().apply {
                put(format(720, "mp4", "h264", 700.0, 70_000_000L))
                put(format(1080, "mp4", "h264", 2400.0, 180_000_000L))
                put(format(480, "webm", "vp9", 400.0, 35_000_000L))
                put(format(1080, "mp4", "h264", 2200.0, 170_000_000L))
                put(format(0, "mhtml", "none", 0.0, 0L))
            })

        val options = YtDlpFormatMapper.parseVideoOptions(info)

        assertEquals(listOf("1080p", "720p", "480p"), options.map { it.resolution })
        assertEquals(listOf("video_1080", "video_720", "video_480"), options.map { it.id })
        assertEquals(180_000_000L, options.first().estimatedSizeBytes)
        assertTrue(options.all { it.requiresMuxing })
    }

    @Test
    fun ignoresFormatsWithoutARealVideoCodec() {
        val info = JSONObject().put("formats", JSONArray().apply {
            put(format(720, "m4a", "none", 128.0, 10_000_000L))
        })

        assertTrue(YtDlpFormatMapper.parseVideoOptions(info).isEmpty())
    }

    @Test
    fun buildsMetadataWithDynamicOptions() {
        val info = JSONObject()
            .put("title", "Demo")
            .put("uploader", "Author")
            .put("duration", 90)
            .put("thumbnail", "https://example.com/thumb.jpg")
            .put("formats", JSONArray().apply {
                put(format(480, "mp4", "h264", 400.0, 35_000_000L))
            })

        val metadata = YtDlpFormatMapper.buildMetadata(
            "https://example.com/video",
            "Demo",
            "Author",
            90,
            "https://example.com/thumb.jpg",
            info
        )

        assertEquals("Demo", metadata.title)
        assertEquals("480p", metadata.videoOptions.single().resolution)
        assertTrue(metadata.audioOptions.isNotEmpty())
    }

    @Test
    fun usesShortSideForPortraitResolutionAndCombinesSeparateStreamSizes() {
        val video = format(1920, "mp4", "avc1.640028", 1800.0, 100_000_000L)
            .put("width", 1080)
            .put("acodec", "none")
        val audio = JSONObject()
            .put("height", 0)
            .put("width", 0)
            .put("ext", "m4a")
            .put("vcodec", "none")
            .put("acodec", "mp4a.40.2")
            .put("filesize_approx", 10_000_000L)
            .put("abr", 128.0)
        val info = JSONObject().put("duration", 60).put("formats", JSONArray().put(video).put(audio))

        val option = YtDlpFormatMapper.parseVideoOptions(info).single()

        assertEquals("1080p", option.resolution)
        assertEquals(110_000_000L, option.estimatedSizeBytes)
    }

    @Test
    fun estimatesByBitrateAndDoesNotInventSizeWhenBitrateIsUnavailable() {
        val estimated = format(720, "mp4", "avc1.4d401f", 0.0, 0L)
            .put("vbr", 800.0)
            .put("acodec", "mp4a.40.2")
        val missing = format(480, "mp4", "avc1.4d401e", 0.0, 0L)
            .put("vbr", 0.0)
            .put("tbr", 0.0)
            .put("acodec", "mp4a.40.2")
        val info = JSONObject().put("duration", 100).put("formats", JSONArray().put(estimated).put(missing))

        val options = YtDlpFormatMapper.parseVideoOptions(info).associateBy { it.resolution }

        assertEquals(10_000_000L, options.getValue("720p").estimatedSizeBytes)
        assertEquals("Tamaño variable", options.getValue("480p").estimatedSizeLabel)
    }

    private fun format(
        height: Int,
        extension: String,
        vcodec: String,
        tbr: Double,
        filesize: Long
    ): JSONObject = JSONObject()
        .put("height", height)
        .put("width", if (height > 0) height * 16 / 9 else 0)
        .put("ext", extension)
        .put("vcodec", vcodec)
        .put("tbr", tbr)
        .put("filesize", filesize)
}
