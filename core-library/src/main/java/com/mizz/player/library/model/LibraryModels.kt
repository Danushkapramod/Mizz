package com.mizz.player.library.model

import kotlinx.serialization.Serializable

enum class LibraryViewMode(val label: String) {
    LIST("List"),
    POSTCARD("Postcard"),
    GRID("Grid")
}

enum class LibrarySection(val label: String) {
    TRACKS("Tracks"),
    FOLDERS("Folders"),
    ALBUMS("Albums"),
    ARTISTS("Artists"),
    GENRES("Genres")
}

enum class LibrarySortOption(val label: String, val defaultHighFirst: Boolean) {
    LATEST("Latest", defaultHighFirst = true),
    TITLE("Title", defaultHighFirst = false),
    ARTIST("Artist", defaultHighFirst = false),
    DURATION("Duration", defaultHighFirst = true),
    SIZE("Size", defaultHighFirst = true);

    fun directionLabel(highFirst: Boolean): String = when (this) {
        LATEST -> if (highFirst) "Newest first" else "Oldest first"
        TITLE, ARTIST -> if (highFirst) "Z → A" else "A → Z"
        DURATION -> if (highFirst) "Longest first" else "Shortest first"
        SIZE -> if (highFirst) "Largest first" else "Smallest first"
    }

    companion object {
        fun fromNameOrDefault(name: String?): LibrarySortOption =
            entries.firstOrNull { it.name == name } ?: TITLE
    }
}

/**
 * Single source of truth for sorting tracks:
 * - `highFirst == true`  (Arrow UP ↑): Highest / Largest / Longest / Newest / Z → A at index 0.
 * - `highFirst == false` (Arrow DOWN ↓): Lowest / Smallest / Shortest / Oldest / A → Z at index 0.
 */
fun sortLibraryTracks(
    tracks: List<AudioTrack>,
    option: LibrarySortOption,
    highFirst: Boolean
): List<AudioTrack> {
    val comparator: Comparator<AudioTrack> = when (option) {
        LibrarySortOption.LATEST -> if (highFirst) {
            compareByDescending<AudioTrack> { it.dateAddedMs }.thenBy { it.title.lowercase() }
        } else {
            compareBy<AudioTrack> { it.dateAddedMs }.thenBy { it.title.lowercase() }
        }
        LibrarySortOption.TITLE -> if (highFirst) {
            compareByDescending<AudioTrack> { it.title.lowercase() }
        } else {
            compareBy<AudioTrack> { it.title.lowercase() }
        }
        LibrarySortOption.ARTIST -> if (highFirst) {
            compareByDescending<AudioTrack> { it.artist.lowercase() }.thenBy { it.title.lowercase() }
        } else {
            compareBy<AudioTrack> { it.artist.lowercase() }.thenBy { it.title.lowercase() }
        }
        LibrarySortOption.DURATION -> if (highFirst) {
            compareByDescending<AudioTrack> { it.durationMs }.thenBy { it.title.lowercase() }
        } else {
            compareBy<AudioTrack> { it.durationMs }.thenBy { it.title.lowercase() }
        }
        LibrarySortOption.SIZE -> if (highFirst) {
            compareByDescending<AudioTrack> { it.sizeBytes }.thenBy { it.title.lowercase() }
        } else {
            compareBy<AudioTrack> { it.sizeBytes }.thenBy { it.title.lowercase() }
        }
    }
    return tracks.sortedWith(comparator)
}

data class TrackTagEditRequest(
    val title: String,
    val artist: String,
    val author: String,
    val album: String,
    val genre: String,
    val year: String = "",
    val newCoverUri: String? = null,
    val clearCover: Boolean = false
)

enum class TrackSourceType {
    LOCAL_FILE,
    SAF_DOCUMENT,
    CUE_VIRTUAL,
    NETWORK_STREAM,
    YOUTUBE_REFERENCE,
    SPOTIFY_REFERENCE
}

@Serializable
data class AudioTrack(
    val id: String,
    val title: String,
    val artist: String,
    val albumArtist: String = "",
    val album: String,
    val genre: String = "",
    val composer: String = "",
    val year: String = "",
    val discNumber: Int = 1,
    val trackNumber: Int = 0,
    val path: String,
    val folderPath: String,
    val contentUri: String = "",
    val artworkUri: String = "",
    val codec: String,
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val bitrateKbps: Int = 0,
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val cueStartMs: Long = 0L,
    val cueEndMs: Long = 0L,
    val sourceType: TrackSourceType = TrackSourceType.LOCAL_FILE,
    val youtubeVideoId: String? = null,
    val isSavedLocally: Boolean = true,
    val dateAddedMs: Long = 0L,
    val hasCustomTags: Boolean = false,
    val externalSourceId: String? = null
) {
    val isLossless: Boolean
        get() = codec.uppercase() in setOf("FLAC", "WAV", "ALAC", "AIFF", "WV", "APE", "DSD", "DSF", "DFF") ||
            codec.uppercase().startsWith("DSD")

    val formatSummary: String
        get() {
            val parts = mutableListOf<String>()
            if (codec.isNotBlank()) parts += codec.uppercase()
            if (sampleRateHz > 0) {
                val rateStr = when {
                    sampleRateHz >= 1_000_000 -> String.format(java.util.Locale.US, "%.2f MHz", sampleRateHz / 1_000_000.0)
                    sampleRateHz % 1000 == 0 -> "${sampleRateHz / 1000} kHz"
                    else -> String.format(java.util.Locale.US, "%.1f kHz", sampleRateHz / 1000.0)
                }
                parts += rateStr
            }
            if (bitDepth > 0) parts += "${bitDepth}-bit"
            return if (parts.isEmpty()) "Audio" else parts.joinToString(" · ")
        }
}

enum class PlaylistSourceFilter(val label: String) {
    ALL("All"),
    LOCAL("Local"),
    YOUTUBE("YouTube"),
    SPOTIFY("Spotify")
}

enum class PlaylistSortOption(val label: String, val defaultHighFirst: Boolean) {
    LATEST("Latest", defaultHighFirst = true),
    TRACK_COUNT("Track Count", defaultHighFirst = true),
    NAME("Name", defaultHighFirst = false),
    LOCAL_SAVED("Local Saved", defaultHighFirst = true);

    fun directionLabel(highFirst: Boolean): String = when (this) {
        LATEST -> if (highFirst) "Newest first" else "Oldest first"
        TRACK_COUNT -> if (highFirst) "Most tracks" else "Fewest tracks"
        NAME -> if (highFirst) "Z → A" else "A → Z"
        LOCAL_SAVED -> if (highFirst) "Most local" else "Fewest local"
    }

    companion object {
        fun fromNameOrDefault(name: String?): PlaylistSortOption =
            entries.firstOrNull { it.name == name } ?: LATEST
    }
}

@Serializable
data class Playlist(
    val id: String,
    val name: String,
    val isYouTubeReference: Boolean = false,
    val youtubeListId: String? = null,
    val sourceUrl: String? = null,
    val artworkUri: String = "",
    val customCoverUri: String = "",
    val trackIds: List<String> = emptyList(),
    val youtubeTracks: List<AudioTrack> = emptyList(),
    val updatedAtMs: Long = 0L
) {
    val trackCount: Int
        get() = if (isYouTubeReference) youtubeTracks.size else trackIds.size

    val effectiveCoverUri: String
        get() = customCoverUri.ifBlank { artworkUri }

    val isSpotifyReference: Boolean
        get() = isYouTubeReference && (
            sourceUrl?.contains("spotify", ignoreCase = true) == true ||
                sourceUrl?.contains("deezer", ignoreCase = true) == true ||
                (youtubeListId.isNullOrBlank() && youtubeTracks.any { it.sourceType == TrackSourceType.SPOTIFY_REFERENCE })
            )

    val sourceFilterCategory: PlaylistSourceFilter
        get() = when {
            !isYouTubeReference -> PlaylistSourceFilter.LOCAL
            isSpotifyReference -> PlaylistSourceFilter.SPOTIFY
            else -> PlaylistSourceFilter.YOUTUBE
        }
}

/**
 * Single source of truth for sorting playlists:
 * - `highFirst == true`  (Arrow UP ↑): Highest / Largest / Most / Newest / Z → A at index 0.
 * - `highFirst == false` (Arrow DOWN ↓): Lowest / Smallest / Fewest / Oldest / A → Z at index 0.
 */
fun sortPlaylists(
    playlists: List<Playlist>,
    option: PlaylistSortOption,
    highFirst: Boolean,
    localSavedCountOf: (Playlist) -> Int
): List<Playlist> {
    val comparator: Comparator<Playlist> = when (option) {
        PlaylistSortOption.LATEST -> if (highFirst) {
            compareByDescending<Playlist> { it.updatedAtMs }.thenBy { it.name.lowercase() }
        } else {
            compareBy<Playlist> { it.updatedAtMs }.thenBy { it.name.lowercase() }
        }
        PlaylistSortOption.TRACK_COUNT -> if (highFirst) {
            compareByDescending<Playlist> { it.trackCount }.thenBy { it.name.lowercase() }
        } else {
            compareBy<Playlist> { it.trackCount }.thenBy { it.name.lowercase() }
        }
        PlaylistSortOption.NAME -> if (highFirst) {
            compareByDescending<Playlist> { it.name.lowercase() }
        } else {
            compareBy<Playlist> { it.name.lowercase() }
        }
        PlaylistSortOption.LOCAL_SAVED -> if (highFirst) {
            compareByDescending<Playlist> { localSavedCountOf(it) }.thenBy { it.name.lowercase() }
        } else {
            compareBy<Playlist> { localSavedCountOf(it) }.thenBy { it.name.lowercase() }
        }
    }
    return playlists.sortedWith(comparator)
}

data class YouTubePlaylistSyncSummary(
    val updatedPlaylist: Playlist,
    val liveYouTubeCount: Int,
    val addedCount: Int,
    val removedCount: Int,
    val savedLocalCount: Int
)

fun isYouTubeTrackSavedLocally(
    ytTrack: AudioTrack,
    localTracks: List<AudioTrack>,
    spotifyToYtmMap: Map<String, String> = emptyMap()
): Boolean = findMatchingLocalTrack(ytTrack, localTracks, spotifyToYtmMap) != null

fun findMatchingLocalTrack(
    remoteTrack: AudioTrack,
    localTracks: List<AudioTrack>,
    spotifyToYtmMap: Map<String, String> = emptyMap()
): AudioTrack? {
    if (remoteTrack.isSavedLocally) return remoteTrack
    val effectiveYtId = remoteTrack.youtubeVideoId?.takeIf { it.isNotBlank() }
        ?: remoteTrack.externalSourceId?.let { spotifyToYtmMap[it] }
    val cleanRemoteTitle = remoteTrack.title.trim()
    val cleanRemotePrimaryArtist = remoteTrack.artist.substringBefore(",").substringBefore("·").trim()
    return localTracks.firstOrNull { local ->
        if (!local.isSavedLocally) return@firstOrNull false
        if (!effectiveYtId.isNullOrBlank() && local.youtubeVideoId == effectiveYtId) return@firstOrNull true
        if (cleanRemoteTitle.isNotEmpty() && local.title.trim().equals(cleanRemoteTitle, ignoreCase = true)) {
            if (remoteTrack.sourceType != TrackSourceType.SPOTIFY_REFERENCE) return@firstOrNull true
            val localArtist = local.artist.trim()
            cleanRemotePrimaryArtist.isEmpty() ||
                localArtist.equals(cleanRemotePrimaryArtist, ignoreCase = true) ||
                localArtist.contains(cleanRemotePrimaryArtist, ignoreCase = true) ||
                cleanRemotePrimaryArtist.contains(localArtist, ignoreCase = true)
        } else false
    }
}

fun resolveYouTubeReferenceTracks(
    youtubeTracks: List<AudioTrack>,
    allTracks: List<AudioTrack>,
    spotifyToYtmMap: Map<String, String> = emptyMap()
): List<AudioTrack> {
    val localSaved = allTracks.filter { it.isSavedLocally }
    if (localSaved.isEmpty()) return youtubeTracks
    return youtubeTracks.map { yt ->
        findMatchingLocalTrack(yt, localSaved, spotifyToYtmMap) ?: yt
    }
}

fun countSavedYouTubeTracks(
    youtubeTracks: List<AudioTrack>,
    allTracks: List<AudioTrack>,
    spotifyToYtmMap: Map<String, String> = emptyMap()
): Int {
    val localSaved = allTracks.filter { it.isSavedLocally }
    if (localSaved.isEmpty()) return 0
    return youtubeTracks.count { yt -> isYouTubeTrackSavedLocally(yt, localSaved, spotifyToYtmMap) }
}

/**
 * Computes an updated YouTube Reference playlist after rechecking live YouTube tracks:
 * - Preserves the user's playlist name and custom cover photo.
 * - Sets the reference list strictly to the current live YouTube playlist tracks (`liveYouTubeCount == freshYouTubeTracks.size`).
 * - Never touches or deletes any locally downloaded audio files or Library track rows.
 * - Computes `savedLocalCount` against the device's locally saved tracks.
 */
fun computeYouTubePlaylistSync(
    existing: Playlist,
    freshYouTubeTracks: List<AudioTrack>,
    allLocalTracks: List<AudioTrack>
): YouTubePlaylistSyncSummary {
    val oldIds = existing.youtubeTracks.map {
        it.externalSourceId?.takeIf(String::isNotBlank)
            ?: it.youtubeVideoId?.takeIf(String::isNotBlank)
            ?: it.id
    }.toSet()
    val newIds = freshYouTubeTracks.map {
        it.externalSourceId?.takeIf(String::isNotBlank)
            ?: it.youtubeVideoId?.takeIf(String::isNotBlank)
            ?: it.id
    }.toSet()
    val addedCount = (newIds - oldIds).size
    val removedCount = (oldIds - newIds).size

    val updatedArtwork = freshYouTubeTracks.firstOrNull { it.artworkUri.isNotBlank() }?.artworkUri
        ?: existing.artworkUri

    val updatedPlaylist = existing.copy(
        artworkUri = updatedArtwork,
        youtubeTracks = freshYouTubeTracks
    )
    val savedCount = countSavedYouTubeTracks(freshYouTubeTracks, allLocalTracks)

    return YouTubePlaylistSyncSummary(
        updatedPlaylist = updatedPlaylist,
        liveYouTubeCount = freshYouTubeTracks.size,
        addedCount = addedCount,
        removedCount = removedCount,
        savedLocalCount = savedCount
    )
}

data class FolderNode(
    val path: String,
    val displayName: String,
    val trackCount: Int,
    val subfolderCount: Int = 0
)
