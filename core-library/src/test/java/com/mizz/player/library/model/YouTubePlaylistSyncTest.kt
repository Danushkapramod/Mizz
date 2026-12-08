package com.mizz.player.library.model

import org.junit.Assert.assertEquals
import org.junit.Test

class YouTubePlaylistSyncTest {

    private fun ytTrack(videoId: String, title: String) = AudioTrack(
        id = "ytref_$videoId",
        title = title,
        artist = "Channel",
        album = "My YT Playlist",
        path = "https://www.youtube.com/watch?v=$videoId",
        folderPath = "/YouTube Reference",
        contentUri = "https://www.youtube.com/watch?v=$videoId",
        artworkUri = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
        codec = "YT-REF",
        sourceType = TrackSourceType.YOUTUBE_REFERENCE,
        youtubeVideoId = videoId,
        isSavedLocally = false
    )

    private fun localTrack(videoId: String, title: String) = AudioTrack(
        id = "ms_$videoId",
        title = title,
        artist = "Channel",
        album = "My YT Playlist",
        path = "/storage/emulated/0/Music/Mizz/Downloads/$title.m4a",
        folderPath = "/storage/emulated/0/Music/Mizz/Downloads",
        codec = "M4A",
        sourceType = TrackSourceType.LOCAL_FILE,
        youtubeVideoId = videoId,
        isSavedLocally = true
    )

    @Test
    fun sync_addsNewSongsAndUpdatesLiveCountAndLocalCount() {
        val existing = Playlist(
            id = "ytref_1",
            name = "Custom Renamed Playlist",
            isYouTubeReference = true,
            youtubeListId = "PL123",
            sourceUrl = "https://www.youtube.com/playlist?list=PL123",
            customCoverUri = "file:///custom_cover.jpg",
            youtubeTracks = listOf(
                ytTrack("vid00000001", "Song One"),
                ytTrack("vid00000002", "Song Two")
            )
        )
        val freshFromYouTube = listOf(
            ytTrack("vid00000001", "Song One"),
            ytTrack("vid00000002", "Song Two"),
            ytTrack("vid00000003", "Song Three"),
            ytTrack("vid00000004", "Song Four")
        )
        val localLibrary = listOf(
            localTrack("vid00000001", "Song One")
        )

        val summary = computeYouTubePlaylistSync(existing, freshFromYouTube, localLibrary)

        assertEquals(4, summary.liveYouTubeCount)
        assertEquals(4, summary.updatedPlaylist.trackCount)
        assertEquals(2, summary.addedCount)
        assertEquals(0, summary.removedCount)
        assertEquals(1, summary.savedLocalCount)
        // Custom name and custom cover photo must be preserved across reloads
        assertEquals("Custom Renamed Playlist", summary.updatedPlaylist.name)
        assertEquals("file:///custom_cover.jpg", summary.updatedPlaylist.customCoverUri)
        assertEquals(
            listOf("vid00000001", "vid00000002", "vid00000003", "vid00000004"),
            summary.updatedPlaylist.youtubeTracks.map { it.youtubeVideoId }
        )
    }

    @Test
    fun sync_whenLocallySavedSongRemovedFromYouTube_liveCountMatchesYouTubeAndLocalLibraryUntouched() {
        val existing = Playlist(
            id = "ytref_2",
            name = "Chill Mix",
            isYouTubeReference = true,
            youtubeListId = "PL456",
            youtubeTracks = listOf(
                ytTrack("vid00000001", "Saved Removed Track"),
                ytTrack("vid00000002", "Saved Kept Track"),
                ytTrack("vid00000003", "Unsaved Kept Track")
            )
        )
        // Song 1 (saved locally) was removed on YouTube; Song 4 was added on YouTube
        val freshFromYouTube = listOf(
            ytTrack("vid00000002", "Saved Kept Track"),
            ytTrack("vid00000003", "Unsaved Kept Track"),
            ytTrack("vid00000004", "Brand New Track")
        )
        val localLibrary = mutableListOf(
            localTrack("vid00000001", "Saved Removed Track"),
            localTrack("vid00000002", "Saved Kept Track")
        )

        val summary = computeYouTubePlaylistSync(existing, freshFromYouTube, localLibrary)

        // YouTube Reference count strictly matches live YouTube playlist count (3)
        assertEquals(3, summary.liveYouTubeCount)
        assertEquals(3, summary.updatedPlaylist.trackCount)
        assertEquals(1, summary.addedCount)
        assertEquals(1, summary.removedCount)
        // Local count matches the 1 remaining locally saved track in the updated playlist
        assertEquals(1, summary.savedLocalCount)
        // Local library list itself was never mutated or pruned
        assertEquals(2, localLibrary.size)

        // Resolving tracks resolves vid00000002 to local file and keeps new/unsaved as YT-REF
        val resolved = resolveYouTubeReferenceTracks(summary.updatedPlaylist.youtubeTracks, localLibrary)
        assertEquals(listOf(true, false, false), resolved.map { it.isSavedLocally })
    }
}
