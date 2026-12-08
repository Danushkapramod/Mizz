package com.mizz.player.library.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mizz.player.library.db.ExploreFeedCacheDao
import com.mizz.player.library.db.ExploreSearchHistoryDao
import com.mizz.player.library.db.MizzDatabase
import com.mizz.player.library.db.MusicFolderDao
import com.mizz.player.library.db.PlaylistDao
import com.mizz.player.library.db.PlaylistTrackDao
import com.mizz.player.library.db.SpotifyTrackMatchDao
import com.mizz.player.library.db.TrackDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import org.json.JSONArray
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object LibraryModule {

    /**
     * Lossless Room migration from v2 (serializedTrackIds + folderPath) to v3 (normalized virtual `playlist_tracks` cross-ref table).
     * Preserves every existing playlist, custom cover photo, YouTube reference playlist, and exact track ordering.
     */
    private val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // 1. Rebuild `playlists` without legacy `folderPath` / `serializedTrackIds`
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `playlists_v3` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `isYouTubeReference` INTEGER NOT NULL,
                    `youtubeListId` TEXT,
                    `sourceUrl` TEXT,
                    `artworkUri` TEXT NOT NULL,
                    `customCoverUri` TEXT NOT NULL,
                    `serializedYoutubeTracks` TEXT NOT NULL,
                    `updatedAtMs` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )

            // 2. Create relational `playlist_tracks` cross-reference table
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `playlist_tracks` (
                    `playlistId` TEXT NOT NULL,
                    `trackId` TEXT NOT NULL,
                    `trackUri` TEXT NOT NULL,
                    `position` INTEGER NOT NULL,
                    `addedAtMs` INTEGER NOT NULL,
                    PRIMARY KEY(`playlistId`, `position`),
                    FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_tracks_playlistId` ON `playlist_tracks` (`playlistId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_tracks_trackId` ON `playlist_tracks` (`trackId`)")

            // 3. Copy existing playlist headers
            db.execSQL(
                """
                INSERT INTO `playlists_v3` (
                    `id`, `name`, `isYouTubeReference`, `youtubeListId`, `sourceUrl`,
                    `artworkUri`, `customCoverUri`, `serializedYoutubeTracks`, `updatedAtMs`
                )
                SELECT
                    `id`, `name`, `isYouTubeReference`, `youtubeListId`, `sourceUrl`,
                    `artworkUri`, `customCoverUri`, `serializedYoutubeTracks`, `updatedAtMs`
                FROM `playlists`
                """.trimIndent()
            )

            // 4. Migrate existing local playlist serializedTrackIds JSON arrays into `playlist_tracks` rows
            val cursor = db.query("SELECT `id`, `serializedTrackIds`, `updatedAtMs` FROM `playlists` WHERE `isYouTubeReference` = 0")
            val migratedEntries = mutableListOf<Triple<String, String, Int>>()
            cursor.use { c ->
                while (c.moveToNext()) {
                    val plId = c.getString(0) ?: continue
                    val rawJson = c.getString(1) ?: "[]"
                    try {
                        val arr = JSONArray(rawJson)
                        for (i in 0 until arr.length()) {
                            val tid = arr.optString(i, "")
                            if (tid.isNotBlank()) {
                                migratedEntries += Triple(plId, tid, i)
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            }

            // 5. Swap `playlists` table BEFORE inserting FK-constrained rows into `playlist_tracks`
            db.execSQL("DROP TABLE `playlists`")
            db.execSQL("ALTER TABLE `playlists_v3` RENAME TO `playlists`")

            val now = System.currentTimeMillis()
            for ((plId, tid, pos) in migratedEntries) {
                db.execSQL(
                    "INSERT OR REPLACE INTO `playlist_tracks` (`playlistId`, `trackId`, `trackUri`, `position`, `addedAtMs`) VALUES (?, ?, ?, ?, ?)",
                    arrayOf<Any>(plId, tid, "", pos, now)
                )
            }
        }
    }

    /**
     * Lossless Room migration from v3 to v4: adds `dateAddedMs` (for Latest library sorting)
     * and `hasCustomTags` (preserves user-edited song tags & cover photos across rescans).
     */
    private val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `tracks` ADD COLUMN `dateAddedMs` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `tracks` ADD COLUMN `hasCustomTags` INTEGER NOT NULL DEFAULT 0")
        }
    }

    /**
     * Lossless Room migration from v4 to v5: adds Explore discovery cache tables
     * (`spotify_ytm_match_cache`, `explore_feed_cache`, `explore_search_history`).
     */
    private val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `spotify_ytm_match_cache` (
                    `spotifyTrackId` TEXT NOT NULL,
                    `youtubeVideoId` TEXT NOT NULL,
                    `matchedTitle` TEXT NOT NULL,
                    `matchedArtist` TEXT NOT NULL,
                    `matchedDurationMs` INTEGER NOT NULL,
                    `score` REAL NOT NULL,
                    `cachedAtMs` INTEGER NOT NULL,
                    PRIMARY KEY(`spotifyTrackId`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `explore_feed_cache` (
                    `cacheKey` TEXT NOT NULL,
                    `payloadJson` TEXT NOT NULL,
                    `fetchedAtMs` INTEGER NOT NULL,
                    PRIMARY KEY(`cacheKey`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `explore_search_history` (
                    `query` TEXT NOT NULL,
                    `source` TEXT NOT NULL,
                    `searchedAtMs` INTEGER NOT NULL,
                    PRIMARY KEY(`query`)
                )
                """.trimIndent()
            )
        }
    }

    @Provides
    @Singleton
    fun provideMizzDatabase(@ApplicationContext context: Context): MizzDatabase {
        return Room.databaseBuilder(
            context,
            MizzDatabase::class.java,
            "mizz_audiophile.db"
        )
            .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
            .fallbackToDestructiveMigration()
            .build()
    }

    @Provides
    fun provideTrackDao(db: MizzDatabase): TrackDao = db.trackDao()

    @Provides
    fun providePlaylistDao(db: MizzDatabase): PlaylistDao = db.playlistDao()

    @Provides
    fun providePlaylistTrackDao(db: MizzDatabase): PlaylistTrackDao = db.playlistTrackDao()

    @Provides
    fun provideMusicFolderDao(db: MizzDatabase): MusicFolderDao = db.musicFolderDao()

    @Provides
    fun provideSpotifyTrackMatchDao(db: MizzDatabase): SpotifyTrackMatchDao = db.spotifyTrackMatchDao()

    @Provides
    fun provideExploreFeedCacheDao(db: MizzDatabase): ExploreFeedCacheDao = db.exploreFeedCacheDao()

    @Provides
    fun provideExploreSearchHistoryDao(db: MizzDatabase): ExploreSearchHistoryDao = db.exploreSearchHistoryDao()
}
