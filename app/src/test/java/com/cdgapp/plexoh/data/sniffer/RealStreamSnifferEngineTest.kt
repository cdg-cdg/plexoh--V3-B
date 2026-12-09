package com.cdgapp.plexoh.data.sniffer

import com.cdgapp.plexoh.domain.model.SnifferFilterConfig
import com.cdgapp.plexoh.domain.model.SnifferMediaTypeFilter
import com.cdgapp.plexoh.domain.model.SnifferQualityFilter
import com.cdgapp.plexoh.domain.model.StreamProtocol
import com.cdgapp.plexoh.data.stub.StubShieldFilterProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RealStreamSnifferEngineTest {

    private fun newSniffer() = RealStreamSnifferEngine(StubShieldFilterProvider())

    @Test
    fun detectsMasterManifestsAndIgnoresTsSegments() {
        val sniffer = newSniffer()

        assertNull(sniffer.inspectNetworkRequest("https://cdn.example.org/hls/seg-001.ts"))
        assertNull(sniffer.inspectNetworkRequest("https://cdn.example.org/dash/chunk_12.m4s"))

        val hls = sniffer.inspectNetworkRequest("https://cdn.example.org/video/1080p/master.m3u8")
        assertNotNull(hls)
        assertEquals(StreamProtocol.HLS, hls?.protocol)
        assertEquals("1080p", hls?.resolutionHint)
        assertEquals("1080p", hls?.videoOptions?.firstOrNull()?.resolution)

        val audio = sniffer.inspectNetworkRequest("https://audio.example.org/track.m4a")
        assertNotNull(audio)
        assertEquals(StreamProtocol.M4A, audio?.protocol)

        val mkv = sniffer.inspectNetworkRequest("https://media.example.org/movie_720p.mkv")
        assertNotNull(mkv)
        assertEquals(StreamProtocol.MKV, mkv?.protocol)
        assertEquals("720p", mkv?.resolutionHint)

        assertEquals(3, sniffer.detectedStreams.value.size)
    }

    @Test
    fun filtersByMediaTypeAndMinQuality() {
        val sniffer = newSniffer()
        val s1080 = sniffer.inspectNetworkRequest("https://cdn.example.org/v_1080p.mp4")!!
        val s480 = sniffer.inspectNetworkRequest("https://cdn.example.org/v_480p.mp4")!!
        val audio = sniffer.inspectNetworkRequest("https://cdn.example.org/song.mp3")!!

        val all = listOf(s1080, s480, audio)

        val video1080Only = RealStreamSnifferEngine.filterStreams(
            all,
            SnifferFilterConfig(
                mediaType = SnifferMediaTypeFilter.VIDEO_ONLY,
                minQuality = SnifferQualityFilter.P1080
            )
        )
        assertEquals(listOf(s1080), video1080Only)

        val audioOnly = RealStreamSnifferEngine.filterStreams(
            all,
            SnifferFilterConfig(
                mediaType = SnifferMediaTypeFilter.AUDIO_ONLY,
                minQuality = SnifferQualityFilter.ALL
            )
        )
        assertEquals(listOf(audio), audioOnly)
    }

    @Test
    fun ignoresMetaAudioStreams() {
        val sniffer = newSniffer()
        val metaHeaders = mapOf("Referer" to "https://www.instagram.com/reels/example/")

        val metaAudio = sniffer.inspectNetworkRequest(
            url = "https://cdn.example.org/audio.m4a",
            headers = metaHeaders
        )!!
        val metaDashAudio = sniffer.inspectNetworkRequest(
            url = "https://cdn.example.org/media/m78/audio.mp4",
            mimeType = "application/octet-stream",
            headers = metaHeaders
        )!!
        assertTrue(metaAudio.isAudioOnly)
        assertTrue(metaDashAudio.isAudioOnly)
        assertNotNull(sniffer.inspectNetworkRequest("https://cdn.example.org/audio.m4a"))

        val metaVideo = sniffer.inspectNetworkRequest(
            url = "https://cdn.example.org/media/m86/video-data",
            headers = metaHeaders
        )
        assertNotNull(metaVideo)
        assertEquals(StreamProtocol.MP4, metaVideo?.protocol)
        val metaVideoStream = requireNotNull(metaVideo)
        assertEquals(
            listOf(metaVideoStream),
            RealStreamSnifferEngine.filterStreams(
                listOf(metaAudio, metaDashAudio, metaVideoStream),
                SnifferFilterConfig(mediaType = SnifferMediaTypeFilter.VIDEO_ONLY)
            )
        )
    }

    @Test
    fun extractsHeightsFromHlsAndDashManifests() {
        val sniffer = newSniffer()
        val hlsBody = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            360.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
            1080.m3u8
        """.trimIndent()
        assertEquals(listOf(360, 1080), sniffer.extractManifestHeights(hlsBody, StreamProtocol.HLS))

        val dashBody = """<MPD><AdaptationSet><Representation height="720"/><Representation height="1080"/></AdaptationSet></MPD>"""
        assertEquals(listOf(720, 1080), sniffer.extractManifestHeights(dashBody, StreamProtocol.DASH))
    }

    @Test
    fun selectsHighestResolutionHlsVariantAndResolvesRelativeUrl() {
        val sniffer = newSniffer()
        val body = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=7200000,RESOLUTION=1280x720,CODECS="avc1.4d401f,mp4a.40.2"
            720/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3500000,RESOLUTION=1920x1080,CODECS="avc1.640028,mp4a.40.2"
            ../1080/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=12000000,RESOLUTION=2560x1440,CODECS="avc1.640032,mp4a.40.2"
            ../1440/index.m3u8
        """.trimIndent()

        val best = sniffer.selectBestHlsVariant(body, "https://cdn.example.org/hls/master.m3u8")

        assertNotNull(best)
        assertEquals(1080, best?.height)
        assertEquals(3_500_000L, best?.bandwidth)
        assertEquals("https://cdn.example.org/1080/index.m3u8", best?.url)
    }

    @Test
    fun doesNotListChildPlaylistsAfterRegisteringMasterManifest() {
        val sniffer = newSniffer()
        val masterUrl = "https://cdn.example.org/hls/master.m3u8"
        val body = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720,CODECS="avc1.4d401f,mp4a.40.2"
            720/index.m3u8
        """.trimIndent()

        sniffer.registerHlsVariants(body, masterUrl)

        assertNull(sniffer.inspectNetworkRequest("https://cdn.example.org/hls/720/index.m3u8"))
    }

    @Test
    fun identifiesMetaHlsWithoutVideoResolutionOrCodecAsAudioOnly() {
        val sniffer = newSniffer()
        val audioPlaylist = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=128000,CODECS="mp4a.40.2"
            audio/index.m3u8
        """.trimIndent()
        val videoPlaylist = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1800000,RESOLUTION=1280x720,CODECS="avc1.4d401f,mp4a.40.2"
            video/index.m3u8
        """.trimIndent()

        assertTrue(sniffer.isAudioOnlyMetaHls(audioPlaylist))
        assertTrue(!sniffer.isAudioOnlyMetaHls(videoPlaylist))
    }

    @Test
    fun normalizesTrackingAndRangeParametersForStrictDeduplication() {
        val sniffer = newSniffer()
        val first = sniffer.inspectNetworkRequest(
            "https://cdn.example.org/video/master.m3u8?token=abc&range=0-100&bytestart=0&__cft__[0]=one&fbclid=123"
        )!!
        val duplicate = sniffer.inspectNetworkRequest(
            "https://cdn.example.org/video/master.m3u8?token=abc&range=100-200&bytestart=100&__cft__[0]=two&fbclid=456"
        )!!

        assertEquals(first.id, duplicate.id)
        assertEquals(1, sniffer.detectedStreams.value.size)
        assertEquals("https://cdn.example.org/video/master.m3u8?token=abc", duplicate.url)
    }

    @Test
    fun capturesSocialPostWithDomTitleAndAuthorInsteadOfCdnName() {
        val sniffer = newSniffer()
        sniffer.recordSocialPost(
            postUrl = "https://www.instagram.com/reel/ABC123/?igshid=tracking",
            title = "A real caption from the post",
            author = "creator_name",
            platform = "Instagram",
            headers = mapOf("Referer" to "https://www.instagram.com/")
        )

        val post = sniffer.detectedStreams.value.single()
        assertEquals("https://www.instagram.com/reel/ABC123", post.url)
        assertEquals("A real caption from the post", post.title)
        assertEquals("creator_name", post.authorOrSite)
        assertEquals(true, post.isPageSource)
    }

    @Test
    fun hidesMetaAudioAndPairsM86WithM78Track() {
        val sniffer = newSniffer()
        val metaHeaders = mapOf("Referer" to "https://www.facebook.com/reel/123")
        val video = sniffer.inspectNetworkRequest(
            url = "https://cdn.example.org/media/123/m86/video.mp4?token=v",
            mimeType = "video/mp4",
            headers = metaHeaders
        )!!
        val audio = sniffer.inspectNetworkRequest(
            url = "https://cdn.example.org/media/123/m78/audio.mp4?token=a",
            mimeType = "audio/mp4",
            headers = metaHeaders
        )!!

        val pairedVideo = sniffer.detectedStreams.value.first { it.id == video.id }
        assertEquals(audio.url, pairedVideo.pairedAudioUrl)
        assertEquals(true, pairedVideo.videoOptions.first().requiresMuxing)
        assertEquals(true, audio.isAudioOnly)
        assertEquals(
            listOf(pairedVideo),
            RealStreamSnifferEngine.filterStreams(
                sniffer.detectedStreams.value,
                SnifferFilterConfig(mediaType = SnifferMediaTypeFilter.VIDEO_ONLY)
            )
        )
    }

    @Test
    fun recordsShortVisitsAndPreservesThemWhenPageStreamsAreCleared() {
        val sniffer = newSniffer()
        sniffer.recordYouTubeShortVisit(
            "https://www.youtube.com/shorts/abc123?feature=share",
            "Short title",
            mapOf("Referer" to "https://www.youtube.com/shorts/abc123")
        )
        sniffer.recordYouTubeShortVisit(
            "https://www.youtube.com/shorts/abc123",
            "Updated title",
            mapOf("Referer" to "https://www.youtube.com/shorts/abc123")
        )
        sniffer.inspectNetworkRequest("https://cdn.example.org/video.mp4")

        sniffer.clearDetectedStreams(preserveYouTubeShorts = true)

        val short = sniffer.detectedStreams.value.single()
        assertEquals(true, short.isYouTubeShort)
        assertEquals("https://www.youtube.com/shorts/abc123", short.url)
        assertEquals("Updated title", short.title)
    }

    @Test
    fun normalizesTrackingParamsFromInstagramReelsAndFacebookShareLinks() {
        val sniffer = newSniffer()
        sniffer.recordSocialPost(
            postUrl = "https://www.instagram.com/reels/XYZ987/?fqnt=1&igsh=abc&utm_source=ig_web_copy_link",
            title = "Reel en plural",
            author = "ig_creator",
            platform = "Instagram",
            headers = mapOf("Referer" to "https://www.instagram.com/")
        )
        sniffer.recordSocialPost(
            postUrl = "https://www.facebook.com/share/r/FB12345/?mibextid=wwXIfr&rdid=xyz",
            title = "Facebook Share Reel",
            author = "fb_creator",
            platform = "Facebook",
            headers = mapOf("Referer" to "https://www.facebook.com/")
        )

        val streams = sniffer.detectedStreams.value
        assertEquals(2, streams.size)
        val fb = streams[0]
        val ig = streams[1]
        assertEquals("https://www.facebook.com/share/r/FB12345", fb.url)
        assertEquals("https://www.instagram.com/reels/XYZ987", ig.url)
        assertEquals("1080p", ig.videoOptions.first().resolution)
        assertEquals("1080p", fb.videoOptions.first().resolution)
    }

    @Test
    fun detectsSocialReelsWhenScanningPageUrlDirectly() {
        val sniffer = newSniffer()
        kotlinx.coroutines.runBlocking {
            val result = sniffer.scanPageStreams("https://www.instagram.com/reel/DIRECT99/?fqnt=track123")
            val detected = result.getOrThrow()
            assertEquals(1, detected.size)
            assertEquals("https://www.instagram.com/reel/DIRECT99", detected.single().url)
            assertEquals("1080p", detected.single().videoOptions.first().resolution)
        }
    }

    @Test
    fun treatsPortrait1080x1920HlsAndDashManifestsAs1080p() {
        val sniffer = newSniffer()
        val hlsPortrait = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=540x960
            540.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4200000,RESOLUTION=1080x1920
            1080.m3u8
        """.trimIndent()
        assertEquals(listOf(540, 1080), sniffer.extractManifestHeights(hlsPortrait, StreamProtocol.HLS))
        assertEquals(1080, sniffer.selectBestHlsVariant(hlsPortrait, "https://cdn.example.org/m.m3u8")?.height)

        val dashPortrait = """
            <MPD><AdaptationSet>
                <Representation width="540" height="960"/>
                <Representation width="1080" height="1920"/>
            </AdaptationSet></MPD>
        """.trimIndent()
        assertEquals(listOf(540, 1080), sniffer.extractManifestHeights(dashPortrait, StreamProtocol.DASH))
    }

    @Test
    fun snifferViewModelKeepsSocialPostsAndUnknownDurationWhileFilteringAdPixels() {
        val sniffer = newSniffer()
        sniffer.recordSocialPost(
            postUrl = "https://m.facebook.com/reel/123456/",
            title = "Reel HD",
            author = "Creator",
            platform = "Facebook",
            headers = emptyMap()
        )
        val unknownDurationStream = sniffer.inspectNetworkRequest("https://cdn.example.org/video.mp4")!!
        val adPixelStream = unknownDurationStream.copy(id = "ad-pixel", url = "https://cdn.example.org/ad.mp4", durationSeconds = 1L)
        val longStream = unknownDurationStream.copy(id = "long-vid", url = "https://cdn.example.org/full.mp4", durationSeconds = 45L)
        val socialPost = sniffer.detectedStreams.value.first { it.isPageSource }

        assertEquals("https://www.facebook.com/reel/123456", socialPost.url)

        val visible = com.cdgapp.plexoh.ui.screens.sniffer.SnifferViewModel.filterVisibleStreams(
            listOf(socialPost, unknownDurationStream, adPixelStream, longStream)
        )
        assertTrue(visible.any { it.id == socialPost.id })
        assertTrue(visible.any { it.id == unknownDurationStream.id })
        assertTrue(visible.any { it.id == longStream.id })
        assertTrue(visible.none { it.id == adPixelStream.id })
    }
}
