package com.cdgapp.plexoh

import com.cdgapp.plexoh.data.url.SocialUrlNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialUrlNormalizerTest {

    @Test
    fun normalizesInstagramAndStripsTrackingParams() {
        val raw = "https://www.instagram.com/reel/ABC123xyz/?igsh=NTc4MTIwNjQ2YQ==&fqnt=foo&utm_source=ig_web_copy_link"
        val normalized = SocialUrlNormalizer.normalize(raw)
        assertEquals("https://www.instagram.com/reel/ABC123xyz/", normalized)
        assertEquals("INSTAGRAM", SocialUrlNormalizer.detectPlatform(normalized))
        assertTrue(SocialUrlNormalizer.isSupportedSocialPostUrl(normalized))
    }

    @Test
    fun unwrapsFacebookRedirectAndKeepsVideoId() {
        val raw = "https://l.facebook.com/l.php?u=https%3A%2F%2Fwww.facebook.com%2Fwatch%2F%3Fv%3D987654321%26mibextid%3DNif5oz&h=AT0"
        val normalized = SocialUrlNormalizer.normalize(raw)
        assertEquals("https://www.facebook.com/watch/?v=987654321", normalized)
        assertEquals("FACEBOOK", SocialUrlNormalizer.detectPlatform(normalized))
        assertTrue(SocialUrlNormalizer.isSupportedSocialPostUrl(normalized))
    }

    @Test
    fun extractsMultipleDeduplicatedSocialUrlsFromSharedText() {
        val sharedText = """
            Mira estos videos:
            https://youtube.com/shorts/dQw4w9WgXcQ?si=share123!
            https://youtube.com/shorts/dQw4w9WgXcQ?feature=share
            https://fb.watch/abcd1234/?mibextid=xyz
            https://www.instagram.com/reels/C9xyz123/?fqnt=1
        """.trimIndent()

        val urls = SocialUrlNormalizer.extractAllHttpUrls(sharedText)
        assertEquals(3, urls.size)
        assertEquals("https://youtube.com/shorts/dQw4w9WgXcQ", urls[0])
        assertEquals("YOUTUBE", SocialUrlNormalizer.detectPlatform(urls[0]))
        assertTrue(SocialUrlNormalizer.isSupportedSocialPostUrl(urls[1]))
        assertTrue(SocialUrlNormalizer.isSupportedSocialPostUrl(urls[2]))
        assertFalse(SocialUrlNormalizer.isSupportedSocialPostUrl("https://www.wikipedia.org/wiki/Kotlin"))
    }

    @Test
    fun rewritesMobileSocialHostsToWwwForFullHdExtraction() {
        assertEquals(
            "https://www.facebook.com/reel/123456789/",
            SocialUrlNormalizer.normalize("https://m.facebook.com/reel/123456789/?mibextid=xyz")
        )
        assertEquals(
            "https://www.facebook.com/watch/?v=98765",
            SocialUrlNormalizer.normalize("https://mbasic.facebook.com/watch/?v=98765")
        )
        assertEquals(
            "https://www.instagram.com/reel/ABC999/",
            SocialUrlNormalizer.normalize("https://m.instagram.com/reel/ABC999/?igsh=foo")
        )
        assertEquals(
            "https://www.youtube.com/watch?v=_QY_QblgBn0",
            SocialUrlNormalizer.normalize("https://m.youtube.com/watch?v=_QY_QblgBn0&si=abc")
        )
    }
}
