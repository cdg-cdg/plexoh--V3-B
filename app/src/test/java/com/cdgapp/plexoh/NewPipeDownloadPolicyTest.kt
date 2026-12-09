package com.cdgapp.plexoh

import com.cdgapp.plexoh.data.engines.newpipe.NewPipeDownloadPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.VideoStream

class NewPipeDownloadPolicyTest {

    @Test
    fun choosesHighestVideoAtOrBelowRequestedResolution() {
        val selected = NewPipeDownloadPolicy.selectVideoStream(
            listOf(
                video("360p", MediaFormat.MPEG_4),
                video("480p", MediaFormat.MPEG_4),
                video("720p", MediaFormat.MPEG_4)
            ),
            480
        )

        assertEquals("480p", selected.resolution)
    }

    @Test
    fun prefersAdaptiveVideoToProgressiveAtSameResolution() {
        val selected = NewPipeDownloadPolicy.selectVideoStream(
            listOf(
                video("720p", MediaFormat.MPEG_4, videoOnly = true),
                video("720p", MediaFormat.WEBM, videoOnly = false)
            ),
            720
        )

        assertTrue(selected.isVideoOnly)
    }

    @Test
    fun createsQualityOptionsAndMarksUnknownFileSizesAsVariable() {
        val options = NewPipeDownloadPolicy.videoFormatOptions(
            listOf(
                video("1080p", MediaFormat.MPEG_4, videoOnly = true),
                video("720p", MediaFormat.MPEG_4, videoOnly = false)
            ),
            listOf(audio(MediaFormat.M4A, bitrate = 128)),
            durationSeconds = 60L
        ).associateBy { it.resolution }

        assertEquals(0L, options.getValue("1080p").estimatedSizeBytes)
        assertEquals("Tamaño variable", options.getValue("1080p").estimatedSizeLabel)
        assertTrue(options.getValue("1080p").requiresMuxing)
        assertEquals("Tamaño variable", options.getValue("720p").estimatedSizeLabel)
    }

    @Test
    fun usesShortSideForPortraitVideoQuality() {
        val options = NewPipeDownloadPolicy.videoFormatOptions(
            listOf(video("1080x1920", MediaFormat.MPEG_4, videoOnly = true)),
            emptyList(),
            durationSeconds = 0L
        )

        assertEquals("1080p", options.single().resolution)
    }

    @Test
    fun prefersRequestedAudioContainerThenHigherBitrate() {
        val selected = NewPipeDownloadPolicy.selectAudioStream(
            listOf(
                audio(MediaFormat.M4A, bitrate = 128),
                audio(MediaFormat.M4A, bitrate = 256),
                audio(MediaFormat.WEBMA, bitrate = 320)
            ),
            "m4a"
        )

        assertEquals(256, selected.averageBitrate)
        assertEquals(MediaFormat.M4A, selected.format)
    }

    @Test
    fun excludesManifestOnlyStreams() {
        val hls = VideoStream.Builder()
            .setId(Stream.ID_UNKNOWN)
            .setContent("https://example.com/master.m3u8", true)
            .setMediaFormat(MediaFormat.MPEG_4)
            .setDeliveryMethod(DeliveryMethod.HLS)
            .setResolution("1080p")
            .setIsVideoOnly(false)
            .build()

        assertFalse(NewPipeDownloadPolicy.isDirectHttpStream(hls))
        assertTrue(NewPipeDownloadPolicy.isDirectHttpStream(video("720p", MediaFormat.MPEG_4)))
    }

    @Test
    fun onlySelectsMp4VideoAndM4aAudioForNativeCompatibleMuxing() {
        val selectedVideo = NewPipeDownloadPolicy.selectVideoStream(
            listOf(
                video("1080p", MediaFormat.MPEG_4),
                video("720p", MediaFormat.WEBM)
            ),
            1080
        )
        val selectedAudio = NewPipeDownloadPolicy.selectAudioStream(
            listOf(
                audio(MediaFormat.WEBMA, bitrate = 320),
                audio(MediaFormat.M4A, bitrate = 128)
            ),
            "m4a"
        )

        assertEquals("1080p", selectedVideo.resolution)
        assertEquals(MediaFormat.M4A, selectedAudio.format)
    }

    @Test
    fun delegatesInsteadOfDowngradingWhenHigherVideoNeedsFfmpeg() {
        val error = runCatching {
            NewPipeDownloadPolicy.selectVideoStream(
                listOf(
                    video("1080p", MediaFormat.WEBM),
                    video("720p", MediaFormat.MPEG_4)
                ),
                1080
            )
        }.exceptionOrNull()

        assertTrue(error?.message.orEmpty().contains("yt-dlp"))
    }

    private fun video(
        resolution: String,
        format: MediaFormat,
        videoOnly: Boolean = false
    ): VideoStream = VideoStream.Builder()
        .setId("video-$resolution-${format.name}")
        .setContent("https://example.com/$resolution-${format.suffix}.mp4", true)
        .setMediaFormat(format)
        .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
        .setResolution(resolution)
        .setIsVideoOnly(videoOnly)
        .build()

    private fun audio(format: MediaFormat, bitrate: Int): AudioStream =
        AudioStream.Builder()
            .setId("audio-${format.name}-$bitrate")
            .setContent("https://example.com/audio-${format.suffix}", true)
            .setMediaFormat(format)
            .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
            .setAverageBitrate(bitrate)
            .build()
}
