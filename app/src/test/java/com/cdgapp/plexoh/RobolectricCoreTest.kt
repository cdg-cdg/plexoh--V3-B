package com.cdgapp.plexoh

import android.content.Context
import androidx.room.Room
import com.cdgapp.plexoh.data.cookies.PlexohCookieManager
import com.cdgapp.plexoh.data.local.FavoriteSiteEntity
import com.cdgapp.plexoh.data.local.HeaderJsonCodec
import com.cdgapp.plexoh.data.local.PlexohDatabase
import com.cdgapp.plexoh.data.local.WatchLaterEntity
import com.cdgapp.plexoh.data.preferences.PlexohPreferences
import com.cdgapp.plexoh.data.shield.RealShieldFilterProvider
import com.cdgapp.plexoh.domain.model.ThemeAccentOption
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class RobolectricCoreTest {

    private lateinit var context: Context
    private lateinit var db: PlexohDatabase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, PlexohDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun preferencesPersistSettingsAndThemeAccent() {
        val prefs = PlexohPreferences(context)
        prefs.setFirstRunCompleted(true)
        prefs.setDownloadSubfolder("PlexohTest")
        prefs.setMaxConcurrentDownloads(2)
        prefs.setThemeAccent(ThemeAccentOption.EMERALD)

        val reloaded = PlexohPreferences(context).state.value
        assertTrue(reloaded.firstRunCompleted)
        assertEquals("PlexohTest", reloaded.downloadSubfolder)
        assertEquals(2, reloaded.maxConcurrentDownloads)
        assertEquals(ThemeAccentOption.EMERALD, reloaded.themeAccent)
    }

    @Test
    fun cookieManagerImportsAndClearsNetscapeCookies() = runBlocking {
        val prefs = PlexohPreferences(context)
        val manager = PlexohCookieManager(context, prefs)
        val netscape = """
            # Netscape HTTP Cookie File
            .example.com	TRUE	/	TRUE	1893456000	session_id	abc123
        """.trimIndent()

        val result = manager.importRawCookies(netscape).getOrThrow()
        assertEquals(1, result.importedCount)
        assertTrue(manager.getCookiesFileIfAvailable()?.exists() == true)

        manager.clearAllCookies()
        assertEquals(0, prefs.state.value.importedCookiesCount)
    }

    @Test
    fun cookieManagerDetectsAuthenticatedYouTubeCookiesOnly() {
        val prefs = PlexohPreferences(context)
        val manager = PlexohCookieManager(context, prefs)

        assertFalse(manager.hasYouTubeAuthCookie(listOf("VISITOR_INFO1_LIVE", "YSC", "SOCS", "PREF")))
        assertTrue(manager.hasYouTubeAuthCookie(listOf("VISITOR_INFO1_LIVE", "__Secure-1PSID")))
        assertTrue(manager.hasYouTubeAuthCookie(listOf("LOGIN_INFO")))
    }

    @Test
    fun cookieManagerDetectsAuthenticatedInstagramCookiesOnly() {
        val prefs = PlexohPreferences(context)
        val manager = PlexohCookieManager(context, prefs)

        assertFalse(manager.hasInstagramAuthCookie(listOf("csrftoken", "mid", "ig_did", "datr")))
        assertTrue(manager.hasInstagramAuthCookie(listOf("csrftoken", "sessionid")))
        assertTrue(manager.hasInstagramAuthCookie(listOf("ds_user_id")))
    }

    @Test
    fun shieldProviderLoadsAssetRulesAndEvaluatesRequests() = runBlocking {
        val provider = RealShieldFilterProvider(context, db.shieldAllowlistDao())
        provider.resetToDefaultRules().getOrThrow()

        val blocked = provider.evaluateRequest("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js")
        assertTrue(blocked.shouldBlock)

        val allowed = provider.evaluateRequest("https://www.wikipedia.org/wiki/Android")
        assertFalse(allowed.shouldBlock)
    }

    @Test
    fun databaseStoresFavoritesAndWatchLaterPlaylists() = runBlocking {
        val favDao = db.favoriteSiteDao()
        favDao.upsert(FavoriteSiteEntity(id = "f1", title = "Wiki", url = "https://wikipedia.org"))
        assertEquals(1, favDao.observeAllFavorites().first().size)

        val wlDao = db.watchLaterDao()
        wlDao.upsert(
            WatchLaterEntity(
                id = "w1",
                title = "Stream 1080p",
                streamUrl = "https://cdn.example.org/master.m3u8",
                headersJson = HeaderJsonCodec.encode(mapOf("Referer" to "https://example.org")),
                playlistName = "Documentales"
            )
        )
        val list = wlDao.observeAll().first()
        assertEquals(1, list.size)
        assertEquals("Documentales", list.first().playlistName)
    }
}
