package com.cdgapp.plexoh.data.shield

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleMatcherTest {

    @Test
    fun parsesHostsEasyListRegexAndRedirects() {
        val raw = """
            # Comment line
            0.0.0.0 doubleclick.net
            ||googlesyndication.com^
            ||popads.net^${'$'}popup
            /\/(ads|pagead)\//
            redirect:clk.tradedoubler.com
        """.trimIndent()

        val rules = RuleListParser.parse(raw)

        assertNotNull(rules.matchesAdOrTracker("https://stats.doubleclick.net/pixel.js", "stats.doubleclick.net"))
        assertNotNull(rules.matchesAdOrTracker("https://pagead2.googlesyndication.com/ad.js", "pagead2.googlesyndication.com"))
        assertNotNull(rules.matchesAdOrTracker("https://example.org/ads/banner.png", "example.org"))
        assertNull(rules.matchesAdOrTracker("https://www.wikipedia.org/wiki/Kotlin", "www.wikipedia.org"))

        assertTrue(rules.matchesRedirectBlacklist("https://popads.net/go?id=1", "popads.net"))
        assertTrue(rules.matchesRedirectBlacklist("https://clk.tradedoubler.com/click?p=1", "clk.tradedoubler.com"))
        assertFalse(rules.matchesRedirectBlacklist("https://duckduckgo.com/?q=kotlin", "duckduckgo.com"))
    }

    @Test
    fun parsesJsonRuleList() {
        val json = """
            {
              "hosts": ["tracker.example.org"],
              "redirects": ["bad-redirect.example"]
            }
        """.trimIndent()

        val rules = RuleListParser.parse(json)

        assertNotNull(rules.matchesAdOrTracker("https://sub.tracker.example.org/collect", "sub.tracker.example.org"))
        assertTrue(rules.matchesRedirectBlacklist("https://bad-redirect.example/jump", "bad-redirect.example"))
    }

    @Test
    fun registrableDomainHandlesSubdomains() {
        assertEquals("example.com", DomainUtils.registrableDomain("www.cdn.example.com"))
        assertEquals("bbc.co.uk", DomainUtils.registrableDomain("news.bbc.co.uk"))
    }
}
