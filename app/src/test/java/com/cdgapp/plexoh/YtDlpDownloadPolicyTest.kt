package com.cdgapp.plexoh

import com.cdgapp.plexoh.data.engines.ytdlp.YtDlpDownloadPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtDlpDownloadPolicyTest {

    @Test
    fun sanitizesOutputTitleAndProvidesFallback() {
        assertEquals("Mi video_[1]", YtDlpDownloadPolicy.sanitizeTitle("Mi video/[1]"))
        assertEquals("Plexoh descarga", YtDlpDownloadPolicy.sanitizeTitle("   "))
    }

    @Test
    fun normalizesAudioExtensionsToSupportedValues() {
        assertEquals("mp3", YtDlpDownloadPolicy.normalizeAudioExtension("MP3"))
        assertEquals("m4a", YtDlpDownloadPolicy.normalizeAudioExtension("unknown"))
        assertEquals("flac", YtDlpDownloadPolicy.normalizeAudioExtension(" flac "))
    }

    @Test
    fun boundsRequestedResolution() {
        assertEquals(720, YtDlpDownloadPolicy.resolutionHeight(null))
        assertEquals(1080, YtDlpDownloadPolicy.resolutionHeight("1080p"))
        assertEquals(144, YtDlpDownloadPolicy.resolutionHeight("72p"))
        assertEquals(4320, YtDlpDownloadPolicy.resolutionHeight("8000p"))
    }

    @Test
    fun videoSelectorAllowsPortraitAndLandscape1080pAndAvoidsPrematureMp4Downgrade() {
        val selector1080 = YtDlpDownloadPolicy.videoFormatSelector()
        assertEquals(
            "bv*[height<=?1920][width<=?1920]+ba/" +
                "b[height<=?1920][width<=?1920]/bv*+ba/b",
            selector1080
        )
        assertTrue(selector1080.endsWith("bv*+ba/b"))

        val selector720 = YtDlpDownloadPolicy.videoFormatSelector("720p")
        assertEquals(
            "bv*[height<=?1280][width<=?1280]+ba/" +
                "b[height<=?1280][width<=?1280]/bv*+ba/b",
            selector720
        )

        assertEquals("bv*+ba/b", YtDlpDownloadPolicy.videoFormatSelector("BEST"))
    }

    @Test
    fun buildsFormatSortWithResolutionFirstAndOptionalAvcTieBreaker() {
        assertEquals("res:1080,vcodec:h264,ext:mp4:m4a", YtDlpDownloadPolicy.videoFormatSort("1080p", true))
        assertEquals("res:720,ext:mp4:m4a", YtDlpDownloadPolicy.videoFormatSort("720p", false))
        assertEquals("res,vcodec:h264,ext:mp4:m4a", YtDlpDownloadPolicy.videoFormatSort("BEST", true))
    }

    @Test
    fun includesFfmpegAndNativeLibrariesInProcessLibraryPath() {
        val paths = YtDlpDownloadPolicy.buildProcessLibraryPath(
            nativeLibraryDir = "/data/app/plexoh/lib/arm64",
            noBackupFilesDir = java.io.File("/data/user/0/com.cdgapp.plexoh/no_backup")
        )
        assertTrue(paths.any { it.endsWith("packages/ffmpeg/usr/lib") })
        assertTrue(paths.any { it.endsWith("packages/python/usr/lib") })
        assertTrue(paths.contains("/data/app/plexoh/lib/arm64"))
    }

    @Test
    fun detectsRetryableYouTubeFormatErrors() {
        assertTrue(
            YtDlpDownloadPolicy.isFormatOrClientRetryableError(
                "ERROR: [youtube] _QY_QblgBn0: Requested format is not available. Use --list-formats"
            )
        )
        assertFalse(YtDlpDownloadPolicy.isFormatOrClientRetryableError("HTTP Error 404: Not Found"))
    }

    @Test
    fun detectsInstagramRestrictedAndTimeoutErrors() {
        assertTrue(YtDlpDownloadPolicy.isInstagramUrl("https://www.instagram.com/reel/DgpJmY1vpTq/"))
        assertTrue(YtDlpDownloadPolicy.isMetaSocialUrl("https://www.instagram.com/reel/DgpJmY1vpTq/"))
        assertTrue(
            YtDlpDownloadPolicy.isTimeoutOrTransientNetworkError(
                "ERROR: [Instagram] DfsxGiBhbp5: Unable to download webpage: timed out (caused by TransportError('timed out'))"
            )
        )
        assertTrue(
            YtDlpDownloadPolicy.isInstagramRestrictedOrAuthError(
                "ERROR: [Instagram] DgbCxjcRea0: This content isn't available to everyone: It can't be seen by certain audiences."
            )
        )
        assertFalse(YtDlpDownloadPolicy.isInstagramRestrictedOrAuthError("HTTP Error 404: Not Found"))
    }

    @Test
    fun audioSelectorFallsBackFromBestAudioToBestProgressiveFormat() {
        assertEquals("bestaudio/best", YtDlpDownloadPolicy.audioFormatSelector())
    }

    @Test
    fun ariaArgumentsEnableParallelConnectionsAndFilenameAllocation() {
        val arguments = YtDlpDownloadPolicy.aria2Arguments()
        assertTrue(arguments.contains("-x 16"))
        assertTrue(arguments.contains("-s 16"))
        assertTrue(arguments.contains("-k 1M"))
        assertTrue(arguments.contains("--file-allocation=none"))
        assertFalse(arguments.contains("--no-verbose"))
    }
}
