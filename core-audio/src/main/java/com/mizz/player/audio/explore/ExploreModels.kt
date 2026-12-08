package com.mizz.player.audio.explore

import com.mizz.player.library.model.AudioTrack
import com.mizz.player.library.model.TrackSourceType
import kotlinx.serialization.Serializable

@Serializable
enum class ExploreSource(val label: String) {
    YTM("YouTube Music"),
    SPOTIFY("Spotify")
}

@Serializable
enum class ExploreSearchCategory(val label: String) {
    ALL("All"),
    SONGS("Songs"),
    ALBUMS("Albums"),
    PLAYLISTS("Playlists"),
    ARTISTS("Artists")
}

@Serializable
enum class ExploreDetailType(val routeSegment: String, val label: String) {
    ALBUM("album", "Album"),
    PLAYLIST("playlist", "Playlist"),
    ARTIST("artist", "Artist");

    companion object {
        fun fromRoute(value: String?): ExploreDetailType =
            entries.firstOrNull { it.routeSegment.equals(value, ignoreCase = true) || it.name.equals(value, ignoreCase = true) }
                ?: PLAYLIST
    }
}

@Serializable
data class ExploreTrack(
    val id: String,
    val source: ExploreSource,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val artworkUrl: String = "",
    val year: String = "",
    val rank: Int? = null,
    val youtubeVideoId: String? = null,
    val spotifyTrackId: String? = null,
    val explicit: Boolean = false,
    val sourceUrl: String = "",
    val isOfficialTopicAudio: Boolean = false
) {
    /**
     * Converts this discovery item into Mizz's canonical [AudioTrack] ready for instant progressive
     * playback, queue auto-advance, Playlists reference saving, and `Mizz/Downloads/` downloading.
     */
    fun toAudioTrack(cachedYtmVideoId: String? = null): AudioTrack {
        val resolvedYtId = youtubeVideoId?.takeIf { it.isNotBlank() } ?: cachedYtmVideoId?.takeIf { it.isNotBlank() }
        val isSpotify = source == ExploreSource.SPOTIFY
        val externalId = spotifyTrackId?.takeIf { it.isNotBlank() } ?: id.takeIf { isSpotify }
        val trackId = when {
            isSpotify && !externalId.isNullOrBlank() -> "spref_$externalId"
            !resolvedYtId.isNullOrBlank() -> "ytref_$resolvedYtId"
            else -> "exp_${id.hashCode().toUInt()}"
        }
        val effectiveUrl = when {
            !resolvedYtId.isNullOrBlank() -> "https://www.youtube.com/watch?v=$resolvedYtId"
            sourceUrl.isNotBlank() -> sourceUrl
            !externalId.isNullOrBlank() -> "https://open.spotify.com/track/${externalId.removePrefix("sp_")}"
            else -> ""
        }
        val effectiveArt = artworkUrl.ifBlank {
            resolvedYtId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }.orEmpty()
        }

        return AudioTrack(
            id = trackId,
            title = title,
            artist = artist.ifBlank { if (isSpotify) "Spotify Artist" else "YouTube Music" },
            albumArtist = artist.substringBefore(",").trim().ifBlank { artist },
            album = album.ifBlank { if (isSpotify) "Spotify" else "YouTube Music" },
            genre = "Music",
            year = year,
            path = effectiveUrl,
            folderPath = if (isSpotify) "/Spotify Reference" else "/YouTube Reference",
            contentUri = effectiveUrl,
            artworkUri = effectiveArt,
            codec = if (isSpotify) "SP-REF" else "YT-REF",
            durationMs = durationMs,
            sourceType = if (isSpotify) TrackSourceType.SPOTIFY_REFERENCE else TrackSourceType.YOUTUBE_REFERENCE,
            youtubeVideoId = resolvedYtId,
            isSavedLocally = false,
            externalSourceId = externalId
        )
    }
}

@Serializable
data class ExploreCollection(
    val id: String,
    val source: ExploreSource,
    val type: ExploreDetailType,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String = "",
    val year: String = "",
    val trackCountLabel: String = "",
    val sourceUrl: String = ""
)

@Serializable
data class ExploreArtistSummary(
    val id: String,
    val source: ExploreSource,
    val name: String,
    val subtitle: String = "",
    val artworkUrl: String = "",
    val sourceUrl: String = ""
)

@Serializable
data class ExploreFeedShelf(
    val id: String,
    val title: String,
    val collections: List<ExploreCollection> = emptyList()
)

@Serializable
data class ExploreHomeFeed(
    val source: ExploreSource,
    val trendingSongs: List<ExploreTrack> = emptyList(),
    val trendingPlaylists: List<ExploreCollection> = emptyList(),
    val newAndTopAlbums: List<ExploreCollection> = emptyList(),
    val extraShelves: List<ExploreFeedShelf> = emptyList(),
    val featuredArtists: List<ExploreArtistSummary> = emptyList(),
    val fetchedAtMs: Long = System.currentTimeMillis(),
    val isFromFallback: Boolean = false
) {
    val isEmpty: Boolean
        get() = trendingSongs.isEmpty() && trendingPlaylists.isEmpty() &&
            newAndTopAlbums.isEmpty() && extraShelves.isEmpty()
}

@Serializable
data class ExploreSearchResult(
    val source: ExploreSource,
    val query: String,
    val category: ExploreSearchCategory,
    val songs: List<ExploreTrack> = emptyList(),
    val albums: List<ExploreCollection> = emptyList(),
    val playlists: List<ExploreCollection> = emptyList(),
    val artists: List<ExploreArtistSummary> = emptyList(),
    val isFromFallback: Boolean = false
) {
    val isEmpty: Boolean
        get() = songs.isEmpty() && albums.isEmpty() && playlists.isEmpty() && artists.isEmpty()
}

@Serializable
data class ExploreDetailPage(
    val source: ExploreSource,
    val type: ExploreDetailType,
    val id: String,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String = "",
    val year: String = "",
    val sourceUrl: String = "",
    val tracks: List<ExploreTrack> = emptyList(),
    val albums: List<ExploreCollection> = emptyList(),
    val singles: List<ExploreCollection> = emptyList()
)
