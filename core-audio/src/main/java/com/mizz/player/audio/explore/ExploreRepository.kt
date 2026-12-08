package com.mizz.player.audio.explore

import com.mizz.player.library.db.ExploreFeedCacheDao
import com.mizz.player.library.db.ExploreFeedCacheEntity
import com.mizz.player.library.db.ExploreSearchHistoryDao
import com.mizz.player.library.db.ExploreSearchHistoryEntity
import com.mizz.player.library.db.SpotifyTrackMatchDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates keyless YouTube Music & Spotify discovery with:
 * - In-memory + Room persistent TTL caching (45 min) so bottom-tab switching is instant and flicker-free.
 * - Graceful stale-cache offline fallback (never crashes or blocks local playback).
 * - Persistent recent search history chips & reactive Spotify -> YouTube video ID match map.
 */
@Singleton
class ExploreRepository @Inject constructor(
    private val ytmClient: YouTubeMusicExploreClient,
    private val spotifyClient: SpotifyExploreClient,
    private val trackMatcher: TrackMatcher,
    private val feedCacheDao: ExploreFeedCacheDao,
    private val searchHistoryDao: ExploreSearchHistoryDao,
    private val matchDao: SpotifyTrackMatchDao
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val homeMemoryCache = ConcurrentHashMap<ExploreSource, ExploreHomeFeed>()
    private val detailMemoryCache = ConcurrentHashMap<String, Pair<Long, ExploreDetailPage>>()

    companion object {
        private const val CACHE_TTL_MS = 45L * 60L * 1000L // 45 minutes
    }

    val recentSearches: Flow<List<ExploreSearchHistoryEntity>> =
        searchHistoryDao.observeRecent(limit = 12)

    val spotifyToYtmVideoMap: Flow<Map<String, String>> =
        matchDao.observeAll().map { rows ->
            rows.associate { it.spotifyTrackId to it.youtubeVideoId }
        }

    fun getMemoryCachedHome(source: ExploreSource): ExploreHomeFeed? = homeMemoryCache[source]

    suspend fun loadHomeFeed(
        source: ExploreSource,
        forceRefresh: Boolean = false
    ): ExploreHomeFeed? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cacheKey = "home_v2_${source.name.lowercase()}"

        if (!forceRefresh) {
            homeMemoryCache[source]?.takeIf { now - it.fetchedAtMs < CACHE_TTL_MS && !it.isEmpty }?.let {
                return@withContext it
            }
            val dbCached = runCatching { feedCacheDao.get(cacheKey) }.getOrNull()
            if (dbCached != null && now - dbCached.fetchedAtMs < CACHE_TTL_MS) {
                val decoded = runCatching { json.decodeFromString<ExploreHomeFeed>(dbCached.payloadJson) }.getOrNull()
                if (decoded != null && !decoded.isEmpty) {
                    homeMemoryCache[source] = decoded
                    return@withContext decoded
                }
            }
        }

        val fresh = when (source) {
            ExploreSource.YTM -> ytmClient.fetchExploreHome()
            ExploreSource.SPOTIFY -> spotifyClient.fetchExploreHome()
        }

        if (fresh != null && !fresh.isEmpty) {
            homeMemoryCache[source] = fresh
            runCatching {
                feedCacheDao.upsert(
                    ExploreFeedCacheEntity(
                        cacheKey = cacheKey,
                        payloadJson = json.encodeToString(fresh),
                        fetchedAtMs = fresh.fetchedAtMs
                    )
                )
            }
            return@withContext fresh
        }

        // Offline / error fallback: return stale cached feed if available instead of blank screen
        homeMemoryCache[source]?.takeIf { !it.isEmpty }?.let { return@withContext it }
        val staleDb = runCatching { feedCacheDao.get(cacheKey) }.getOrNull()
        staleDb?.let {
            runCatching { json.decodeFromString<ExploreHomeFeed>(it.payloadJson) }.getOrNull()
        }?.takeIf { !it.isEmpty }
    }

    suspend fun search(
        source: ExploreSource,
        query: String,
        category: ExploreSearchCategory
    ): ExploreSearchResult? = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext ExploreSearchResult(source, clean, category)
        when (source) {
            ExploreSource.YTM -> ytmClient.search(clean, category)
            ExploreSource.SPOTIFY -> spotifyClient.search(clean, category)
        }
    }

    suspend fun recordSearchQuery(query: String, source: ExploreSource) = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext
        runCatching {
            searchHistoryDao.upsert(
                ExploreSearchHistoryEntity(
                    query = clean,
                    source = source.name,
                    searchedAtMs = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun removeSearchHistory(query: String) = withContext(Dispatchers.IO) {
        runCatching { searchHistoryDao.deleteQuery(query) }
    }

    suspend fun clearSearchHistory() = withContext(Dispatchers.IO) {
        runCatching { searchHistoryDao.clearAll() }
    }

    suspend fun loadDetailPage(
        source: ExploreSource,
        type: ExploreDetailType,
        id: String,
        forceRefresh: Boolean = false
    ): ExploreDetailPage? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cacheKey = "detail_${source.name.lowercase()}_${type.routeSegment}_$id"

        if (!forceRefresh) {
            detailMemoryCache[cacheKey]?.takeIf { now - it.first < CACHE_TTL_MS }?.second?.let {
                return@withContext it
            }
            val dbCached = runCatching { feedCacheDao.get(cacheKey) }.getOrNull()
            if (dbCached != null && now - dbCached.fetchedAtMs < CACHE_TTL_MS) {
                val decoded = runCatching { json.decodeFromString<ExploreDetailPage>(dbCached.payloadJson) }.getOrNull()
                if (decoded != null) {
                    detailMemoryCache[cacheKey] = dbCached.fetchedAtMs to decoded
                    return@withContext decoded
                }
            }
        }

        val fresh = when (source) {
            ExploreSource.YTM -> ytmClient.fetchDetail(type, id)
            ExploreSource.SPOTIFY -> spotifyClient.fetchDetail(type, id)
        }

        if (fresh != null) {
            detailMemoryCache[cacheKey] = now to fresh
            runCatching {
                feedCacheDao.upsert(
                    ExploreFeedCacheEntity(
                        cacheKey = cacheKey,
                        payloadJson = json.encodeToString(fresh),
                        fetchedAtMs = now
                    )
                )
            }
            return@withContext fresh
        }

        detailMemoryCache[cacheKey]?.second ?: runCatching {
            feedCacheDao.get(cacheKey)?.let { json.decodeFromString<ExploreDetailPage>(it.payloadJson) }
        }.getOrNull()
    }

    suspend fun resolveSpotifyTrackToYouTubeId(
        spotifyTrackId: String?,
        title: String,
        artist: String,
        durationMs: Long
    ): TrackMatchResult? = trackMatcher.resolveYouTubeVideoId(spotifyTrackId, title, artist, durationMs)
}
