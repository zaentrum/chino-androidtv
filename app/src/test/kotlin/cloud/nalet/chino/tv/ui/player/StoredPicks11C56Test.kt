package cloud.nalet.chino.tv.ui.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import cloud.nalet.chino.tv.data.api.AudioTrackPick
import cloud.nalet.chino.tv.ui.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Change 11.C56: which track a kept pick names, and which plays take one. */
@RunWith(RobolectricTestRunner::class)
class StoredPicks11C56Test {
    private fun track(id: String, channels: Int, language: String = "en", role: Int = 0) = AudioTrack(
        id = id,
        label = id,
        selected = false,
        group = Tracks.Group(
            TrackGroup(
                Format.Builder().setSampleMimeType("audio/eac3").setChannelCount(channels).setRoleFlags(role).build(),
            ),
            false,
            intArrayOf(C.FORMAT_HANDLED),
            booleanArrayOf(false),
        ),
        trackIndex = 0,
        language = language,
    )

    private val english = AudioTrackPick(language = "en", commentary = false, described = false)

    @Test
    fun `11_C56 of a 5_1 track and its stereo twin the output decides`() {
        val both = listOf(track("5.1", 6), track("stereo", 2))
        assertEquals("5.1", storedAudio(both, english, emptyList(), surround = true)?.id)
        assertEquals("stereo", storedAudio(both, english, emptyList(), surround = false)?.id)
        assertEquals("5.1", storedAudio(listOf(both[0]), english, emptyList(), surround = false)?.id)
    }

    @Test
    fun `11_C56 a described track is not the plain one, nor the plain one it`() {
        val tracks = listOf(track("plain", 2), track("described", 2, role = C.ROLE_FLAG_DESCRIBES_VIDEO))
        assertEquals("plain", storedAudio(tracks, english, emptyList(), surround = false)?.id)
        assertEquals("described", storedAudio(tracks, english.copy(described = true), emptyList(), false)?.id)
        assertNull(storedAudio(tracks, english.copy(commentary = true), emptyList(), false))
    }

    @Test
    fun `11_C56 Zap's scene and an extra take no kept pick, a resume and start over do`() {
        assertTrue(PlayMode.Title("t1").takesStoredPicks)
        assertTrue(PlayMode.Title("t1", resumeSec = 600).takesStoredPicks)
        assertTrue(PlayMode.Title("t1", fromStart = true).takesStoredPicks)
        assertFalse(PlayMode.Title("t1", resumeSec = 600, fromZap = true).takesStoredPicks)
        assertFalse(PlayMode.Extra("t1", "x").takesStoredPicks)
        assertTrue(Routes.player("t1", resumeSec = 600, fromZap = true).endsWith("&zap=true"))
    }

    @Test
    fun `11_C56 a language is matched by its tag, a plain one standing for the whole`() {
        val tracks = listOf(track("brazil", 2, language = "pt-BR"), track("portugal", 2, language = "pt-PT"))
        fun found(want: String, among: List<AudioTrack> = tracks) =
            storedAudio(among, english.copy(language = want), emptyList(), surround = false)?.id
        assertEquals("portugal", found("pt-PT"))
        assertEquals("brazil", found("pt"))
        assertNull(found("pt-AO"))
        assertEquals("plain", found("pt-BR", listOf(track("plain", 2, language = "pt"))))
        assertEquals("exact", found("pt", listOf(tracks[0], track("exact", 2, language = "pt"))))
        assertNull(found("zh-Hant", listOf(track("hans", 2, language = "zh-Hans"))))
        assertEquals("pt-BR", audioPickOf(tracks[0], emptyList()).language)
    }
}
