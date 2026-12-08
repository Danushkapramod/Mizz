package com.mizz.player.library.model

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistSortAndFilterTest {

    private fun localPlaylist(id: String, name: String, count: Int, updatedAt: Long) = Playlist(
        id = id,
        name = name,
        isYouTubeReference = false,
        trackIds = List(count) { "t_$it" },
        updatedAtMs = updatedAt
    )

    private fun ytPlaylist(id: String, name: String, count: Int, updatedAt: Long) = Playlist(
        id = id,
        name = name,
        isYouTubeReference = true,
        youtubeListId = "PL_$id",
        sourceUrl = "https://www.youtube.com/playlist?list=PL_$id",
        youtubeTracks = List(count) { idx ->
            AudioTrack(
                id = "yt_${id}_$idx",
                title = "Track $idx",
                artist = "Artist",
                album = name,
                path = "https://www.youtube.com/watch?v=vid$idx",
                folderPath = "/YouTube Reference",
                codec = "YT-REF",
                sourceType = TrackSourceType.YOUTUBE_REFERENCE,
                youtubeVideoId = "vid$idx",
                isSavedLocally = false
            )
        },
        updatedAtMs = updatedAt
    )

    private fun spotifyPlaylist(id: String, name: String, count: Int, updatedAt: Long) = Playlist(
        id = id,
        name = name,
        isYouTubeReference = true,
        youtubeListId = null,
        sourceUrl = "https://open.spotify.com/playlist/37i9dQZEVXbMDoHDwVN2tF",
        youtubeTracks = List(count) { idx ->
            AudioTrack(
                id = "sp_${id}_$idx",
                title = "SpTrack $idx",
                artist = "Artist",
                album = name,
                path = "https://open.spotify.com/track/id$idx",
                folderPath = "/Spotify Reference",
                codec = "SP-REF",
                sourceType = TrackSourceType.SPOTIFY_REFERENCE,
                isSavedLocally = false,
                externalSourceId = "sp_id$idx"
            )
        },
        updatedAtMs = updatedAt
    )

    @Test
    fun sourceFilterCategory_classifiesLocalYouTubeAndSpotifyAccurately() {
        val local = localPlaylist("p1", "Desk Mix", 5, 100L)
        val yt = ytPlaylist("p2", "Calm2", 25, 200L)
        val sp = spotifyPlaylist("p3", "Top 50 Global", 50, 300L)

        assertEquals(PlaylistSourceFilter.LOCAL, local.sourceFilterCategory)
        assertEquals(PlaylistSourceFilter.YOUTUBE, yt.sourceFilterCategory)
        assertEquals(PlaylistSourceFilter.SPOTIFY, sp.sourceFilterCategory)
    }

    @Test
    fun sortPlaylists_followsStrictArrowUpHighestAndArrowDownLowestConvention() {
        val pOldSmall = localPlaylist("p1", "Bravo", count = 5, updatedAt = 1000L)
        val pMid = ytPlaylist("p2", "Alpha", count = 20, updatedAt = 2000L)
        val pNewLarge = spotifyPlaylist("p3", "Charlie", count = 50, updatedAt = 3000L)
        val all = listOf(pOldSmall, pNewLarge, pMid)
        val savedCounts = mapOf("p1" to 5, "p2" to 12, "p3" to 2)

        // LATEST: ↑ newest first, ↓ oldest first
        assertEquals(
            listOf("p3", "p2", "p1"),
            sortPlaylists(all, PlaylistSortOption.LATEST, highFirst = true) { savedCounts[it.id] ?: 0 }.map { it.id }
        )
        assertEquals(
            listOf("p1", "p2", "p3"),
            sortPlaylists(all, PlaylistSortOption.LATEST, highFirst = false) { savedCounts[it.id] ?: 0 }.map { it.id }
        )

        // TRACK_COUNT: ↑ most tracks first, ↓ fewest first
        assertEquals(
            listOf("p3", "p2", "p1"),
            sortPlaylists(all, PlaylistSortOption.TRACK_COUNT, highFirst = true) { savedCounts[it.id] ?: 0 }.map { it.id }
        )
        assertEquals(
            listOf("p1", "p2", "p3"),
            sortPlaylists(all, PlaylistSortOption.TRACK_COUNT, highFirst = false) { savedCounts[it.id] ?: 0 }.map { it.id }
        )

        // LOCAL_SAVED: ↑ most locally saved first, ↓ fewest first
        assertEquals(
            listOf("p2", "p1", "p3"),
            sortPlaylists(all, PlaylistSortOption.LOCAL_SAVED, highFirst = true) { savedCounts[it.id] ?: 0 }.map { it.id }
        )
        assertEquals(
            listOf("p3", "p1", "p2"),
            sortPlaylists(all, PlaylistSortOption.LOCAL_SAVED, highFirst = false) { savedCounts[it.id] ?: 0 }.map { it.id }
        )

        // NAME: ↓ A -> Z, ↑ Z -> A
        assertEquals(
            listOf("Alpha", "Bravo", "Charlie"),
            sortPlaylists(all, PlaylistSortOption.NAME, highFirst = false) { savedCounts[it.id] ?: 0 }.map { it.name }
        )
        assertEquals(
            listOf("Charlie", "Bravo", "Alpha"),
            sortPlaylists(all, PlaylistSortOption.NAME, highFirst = true) { savedCounts[it.id] ?: 0 }.map { it.name }
        )
    }
}
