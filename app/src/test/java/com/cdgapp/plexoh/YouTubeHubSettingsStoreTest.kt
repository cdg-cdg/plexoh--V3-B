package com.cdgapp.plexoh

import com.cdgapp.plexoh.data.preferences.YouTubeHubQuality
import com.cdgapp.plexoh.data.preferences.YouTubeHubSettingsStore
import com.cdgapp.plexoh.data.preferences.YouTubeHubTab
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class YouTubeHubSettingsStoreTest {

    @Test
    fun persistsInitialTabVisibilityAndQualitySettings() = runBlocking {
        val store = YouTubeHubSettingsStore(RuntimeEnvironment.getApplication())

        store.setInitialTab(YouTubeHubTab.SHORTS)
        store.setShowLikesInVideos(true)
        store.setPlaybackQuality(YouTubeHubQuality.P720)
        store.setPreferredAudioLanguage("es")
        store.setPreferredSubtitleLanguage("es-419")
        store.setAutoAdvanceShorts(true)

        val settings = store.settings.first()
        assertEquals(YouTubeHubTab.SHORTS, settings.initialTab)
        assertTrue(settings.showLikesInVideos)
        assertEquals(YouTubeHubQuality.P720, settings.playbackQuality)
        assertEquals("es", settings.preferredAudioLanguage)
        assertEquals("es-419", settings.preferredSubtitleLanguage)
        assertTrue(settings.autoAdvanceShorts)
    }
}
