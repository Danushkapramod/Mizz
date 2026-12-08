package com.mizz.player.library.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "tracks")
data class TrackEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val albumArtist: String,
    val album: String,
    val genre: String,
    val composer: String,
    val year: String,
    val discNumber: Int,
    val trackNumber: Int,
    val path: String,
    val folderPath: String,
    val contentUri: String,
    val artworkUri: String,
    val codec: String,
    val sampleRateHz: Int,
    val bitDepth: Int,
    val bitrateKbps: Int,
    val durationMs: Long,
    val sizeBytes: Long,
    val cueStartMs: Long,
    val cueEndMs: Long,
    val sourceType: String,
    val youtubeVideoId: String?,
    val isSavedLocally: Boolean,
    val dateAddedMs: Long = 0L,
    val hasCustomTags: Boolean = false
)

/**
 * Standard database-backed virtual playlist header.
 * Never creates storage folders or moves/modifies any user audio files on disk.
 */
@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val isYouTubeReference: Boolean,
    val youtubeListId: String?,
    val sourceUrl: String?,
    val artworkUri: String,
    val customCoverUri: String,
    val serializedYoutubeTracks: String,
    val updatedAtMs: Long
)

/**
 * Normalized relational join table mapping playlists -> track references with explicit sort order (`position`).
 * Allows the same audio track to belong to multiple playlists simultaneously without moving or duplicating files.
 */
@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "position"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("playlistId"), Index("trackId")]
)
data class PlaylistTrackCrossRef(
    val playlistId: String,
    val trackId: String,
    val trackUri: String,
    val position: Int,
    val addedAtMs: Long
)

@Entity(tableName = "music_folders")
data class MusicFolderEntity(
    @PrimaryKey val treeUri: String,
    val displayName: String,
    val addedAtMs: Long
)

/**
 * Persistent cache mapping Spotify / external catalog track IDs -> best matched YouTube Music video IDs
 * so repeat playback and downloads are instant without re-querying YouTube Music search.
 */
@Entity(tableName = "spotify_ytm_match_cache")
data class SpotifyTrackMatchEntity(
    @PrimaryKey val spotifyTrackId: String,
    val youtubeVideoId: String,
    val matchedTitle: String,
    val matchedArtist: String,
    val matchedDurationMs: Long,
    val score: Double,
    val cachedAtMs: Long
)

/**
 * Persistent TTL cache (45 min) for Explore Home feeds and Album/Playlist/Artist detail pages
 * so switching tabs or reopening the app renders immediately without network flicker.
 */
@Entity(tableName = "explore_feed_cache")
data class ExploreFeedCacheEntity(
    @PrimaryKey val cacheKey: String,
    val payloadJson: String,
    val fetchedAtMs: Long
)

/**
 * Persistent recent search history chips for the Explore search bar.
 */
@Entity(tableName = "explore_search_history")
data class ExploreSearchHistoryEntity(
    @PrimaryKey val query: String,
    val source: String,
    val searchedAtMs: Long
)

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks ORDER BY title COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE id = :trackId LIMIT 1")
    suspend fun getById(trackId: String): TrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<TrackEntity>)

    @Query("UPDATE tracks SET title = :newTitle WHERE id = :trackId")
    suspend fun updateTitle(trackId: String, newTitle: String)

    @Query("DELETE FROM tracks WHERE id = :trackId")
    suspend fun deleteById(trackId: String)

    @Query("DELETE FROM tracks WHERE id IN (:trackIds)")
    suspend fun deleteByIds(trackIds: List<String>)
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY updatedAtMs DESC")
    fun observeAll(): Flow<List<PlaylistEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(playlist: PlaylistEntity)

    @Query("UPDATE playlists SET name = :newName, updatedAtMs = :updatedAtMs WHERE id = :playlistId")
    suspend fun rename(playlistId: String, newName: String, updatedAtMs: Long)

    @Query("UPDATE playlists SET customCoverUri = :coverUri, updatedAtMs = :updatedAtMs WHERE id = :playlistId")
    suspend fun updateCustomCover(playlistId: String, coverUri: String, updatedAtMs: Long)

    @Query("UPDATE playlists SET artworkUri = :artworkUri, updatedAtMs = :updatedAtMs WHERE id = :playlistId")
    suspend fun updateFallbackArtwork(playlistId: String, artworkUri: String, updatedAtMs: Long)

    @Query("UPDATE playlists SET updatedAtMs = :updatedAtMs WHERE id = :playlistId")
    suspend fun touch(playlistId: String, updatedAtMs: Long)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deleteById(playlistId: String)
}

@Dao
interface PlaylistTrackDao {
    @Query("SELECT * FROM playlist_tracks ORDER BY playlistId ASC, position ASC")
    fun observeAll(): Flow<List<PlaylistTrackCrossRef>>

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC")
    suspend fun getForPlaylist(playlistId: String): List<PlaylistTrackCrossRef>

    @Query("SELECT MAX(position) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun maxPosition(playlistId: String): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(ref: PlaylistTrackCrossRef)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(refs: List<PlaylistTrackCrossRef>)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun clearPlaylist(playlistId: String)

    @Query("UPDATE playlist_tracks SET trackId = :newTrackId WHERE trackId = :oldTrackId")
    suspend fun remapTrackId(oldTrackId: String, newTrackId: String)

    @Transaction
    suspend fun replacePlaylistEntries(playlistId: String, refs: List<PlaylistTrackCrossRef>) {
        clearPlaylist(playlistId)
        if (refs.isNotEmpty()) {
            insertAll(refs.mapIndexed { idx, r -> r.copy(position = idx) })
        }
    }
}

@Dao
interface MusicFolderDao {
    @Query("SELECT * FROM music_folders ORDER BY addedAtMs ASC")
    fun observeAll(): Flow<List<MusicFolderEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(folder: MusicFolderEntity)

    @Query("DELETE FROM music_folders WHERE treeUri = :treeUri")
    suspend fun deleteByUri(treeUri: String)
}

@Dao
interface SpotifyTrackMatchDao {
    @Query("SELECT * FROM spotify_ytm_match_cache")
    fun observeAll(): Flow<List<SpotifyTrackMatchEntity>>

    @Query("SELECT * FROM spotify_ytm_match_cache WHERE spotifyTrackId = :spotifyTrackId LIMIT 1")
    suspend fun getMatch(spotifyTrackId: String): SpotifyTrackMatchEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(match: SpotifyTrackMatchEntity)

    @Query("DELETE FROM spotify_ytm_match_cache WHERE cachedAtMs < :cutoffMs")
    suspend fun pruneOlderThan(cutoffMs: Long)
}

@Dao
interface ExploreFeedCacheDao {
    @Query("SELECT * FROM explore_feed_cache WHERE cacheKey = :cacheKey LIMIT 1")
    suspend fun get(cacheKey: String): ExploreFeedCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ExploreFeedCacheEntity)

    @Query("DELETE FROM explore_feed_cache WHERE cacheKey = :cacheKey")
    suspend fun delete(cacheKey: String)

    @Query("DELETE FROM explore_feed_cache WHERE fetchedAtMs < :cutoffMs")
    suspend fun pruneOlderThan(cutoffMs: Long)
}

@Dao
interface ExploreSearchHistoryDao {
    @Query("SELECT * FROM explore_search_history ORDER BY searchedAtMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 12): Flow<List<ExploreSearchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ExploreSearchHistoryEntity)

    @Query("DELETE FROM explore_search_history WHERE `query` = :query")
    suspend fun deleteQuery(query: String)

    @Query("DELETE FROM explore_search_history")
    suspend fun clearAll()
}

@Database(
    entities = [
        TrackEntity::class,
        PlaylistEntity::class,
        PlaylistTrackCrossRef::class,
        MusicFolderEntity::class,
        SpotifyTrackMatchEntity::class,
        ExploreFeedCacheEntity::class,
        ExploreSearchHistoryEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class MizzDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun playlistTrackDao(): PlaylistTrackDao
    abstract fun musicFolderDao(): MusicFolderDao
    abstract fun spotifyTrackMatchDao(): SpotifyTrackMatchDao
    abstract fun exploreFeedCacheDao(): ExploreFeedCacheDao
    abstract fun exploreSearchHistoryDao(): ExploreSearchHistoryDao
}
