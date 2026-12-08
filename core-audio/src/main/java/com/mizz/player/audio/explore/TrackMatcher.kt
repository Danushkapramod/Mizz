package com.mizz.player.audio.explore

import com.mizz.player.library.db.SpotifyTrackMatchDao
import com.mizz.player.library.db.SpotifyTrackMatchEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

data class TrackMatchResult(
    val youtubeVideoId: String,
    val matchedTitle: String,
    val matchedArtist: String,
    val matchedDurationMs: Long,
    val score: Double
)

/**
 * Smart keyless Audio Bridge (`Spotify / External Catalog Track` -> best `YouTube Music` audio stream):
 * - Checks in-memory map + Room `spotify_ytm_match_cache` first (0 ms repeat hits).
 * - Queries YouTube Music Songs using `"{cleanTitle} {primaryArtist}"`.
 * - Scores candidates favoring official Topic / ATV audio tracks and duration within `±8s`,
 *   while penalizing live covers, slowed/reverb, karaoke, sped-up, or long-intro music videos
 *   unless explicitly present in the target track title.
 */
@Singleton
class TrackMatcher @Inject constructor(
    private val ytmClient: YouTubeMusicExploreClient,
    private val matchDao: SpotifyTrackMatchDao
) {
    private val memoryCache = ConcurrentHashMap<String, String>()

    companion object {
        private val VERSION_MODIFIERS = listOf(
            "live", "cover", "karaoke", "instrumental", "slowed", "reverb",
            "sped up", "speed up", "nightcore", "8d", "remix", "acoustic",
            "official video", "music video", "lyric video", "lyrics", "extended", "mashup"
        )
        private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
        private val NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]+")
        private val FEAT_BRACKET_REGEX = Regex("\\s*[\\(\\[]\\s*(?:feat\\.?|ft\\.?|with)\\s+[^\\)\\]]+[\\)\\]]", RegexOption.IGNORE_CASE)
        private val FEAT_INLINE_REGEX = Regex("\\s+(?:feat\\.?|ft\\.?)\\s+.*$", RegexOption.IGNORE_CASE)

        /**
         * Pure ranking algorithm directly unit-tested on JVM.
         */
        fun rankBestCandidate(
            targetTitle: String,
            targetArtist: String,
            targetDurationMs: Long,
            candidates: List<ExploreTrack>
        ): TrackMatchResult? {
            if (candidates.isEmpty()) return null
            val normTargetTitle = normalizeCoreTitle(targetTitle)
            val targetTitleLower = normalizeRaw(targetTitle)
            val targetTokens = normTargetTitle.split(" ").filter { it.length >= 2 }.toSet()
            val primaryArtist = normalizeRaw(
                targetArtist.substringBefore(",").substringBefore("&").substringBefore("·").trim()
            )
            val artistTokens = primaryArtist.split(" ").filter { it.length >= 2 }.toSet()

            var best: TrackMatchResult? = null
            for (cand in candidates) {
                val vid = cand.youtubeVideoId?.takeIf { it.length == 11 } ?: continue
                val normCandTitle = normalizeCoreTitle(cand.title)
                val candTitleLower = normalizeRaw(cand.title)
                val candArtistLower = normalizeRaw(cand.artist)
                val candTokens = normCandTitle.split(" ").filter { it.length >= 2 }.toSet()

                var score = 0.0

                // 1. Title similarity (exact match / token Jaccard overlap)
                when {
                    normCandTitle == normTargetTitle && normTargetTitle.isNotEmpty() -> score += 50.0
                    normTargetTitle.isNotEmpty() &&
                        (normCandTitle.contains(normTargetTitle) || normTargetTitle.contains(normCandTitle)) -> score += 34.0
                    targetTokens.isNotEmpty() && candTokens.isNotEmpty() -> {
                        val overlap = targetTokens.intersect(candTokens).size.toDouble()
                        val union = targetTokens.union(candTokens).size.toDouble()
                        score += (overlap / union) * 40.0
                    }
                }

                // 2. Artist similarity
                if (primaryArtist.isNotEmpty()) {
                    when {
                        candArtistLower == primaryArtist -> score += 32.0
                        candArtistLower.contains(primaryArtist) || primaryArtist.contains(candArtistLower) -> score += 26.0
                        candTitleLower.contains(primaryArtist) -> score += 14.0
                        artistTokens.isNotEmpty() -> {
                            val aTokens = candArtistLower.split(" ").filter { it.length >= 2 }.toSet()
                            val hit = artistTokens.intersect(aTokens).size.toDouble() / artistTokens.size.toDouble()
                            score += hit * 22.0
                        }
                    }
                }

                // 3. Official Topic / ATV auto-generated audio bonus
                if (cand.isOfficialTopicAudio || cand.artist.contains(" - Topic", ignoreCase = true)) {
                    score += 18.0
                }

                // 4. Duration proximity (`±8s` ideal window; penalize long-intro music videos or clips)
                if (targetDurationMs > 10_000L && cand.durationMs > 10_000L) {
                    val diffMs = abs(targetDurationMs - cand.durationMs)
                    score += when {
                        diffMs <= 3_000L -> 28.0
                        diffMs <= 8_000L -> 22.0
                        diffMs <= 15_000L -> 10.0
                        diffMs <= 25_000L -> -12.0
                        diffMs <= 45_000L -> -26.0
                        else -> -45.0
                    }
                }

                // 5. Penalize unwanted live/cover/slowed/reverb/remix/video variants unless requested
                for (mod in VERSION_MODIFIERS) {
                    val targetWantsMod = targetTitleLower.contains(mod)
                    val candHasMod = candTitleLower.contains(mod) || candArtistLower.contains(mod)
                    if (candHasMod && !targetWantsMod) {
                        score -= if (mod in setOf("slowed", "reverb", "sped up", "speed up", "nightcore", "8d", "karaoke", "cover")) {
                            42.0
                        } else {
                            28.0
                        }
                    } else if (candHasMod && targetWantsMod) {
                        score += 14.0
                    }
                }

                if (best == null || score > best.score) {
                    best = TrackMatchResult(
                        youtubeVideoId = vid,
                        matchedTitle = cand.title,
                        matchedArtist = cand.artist,
                        matchedDurationMs = cand.durationMs,
                        score = score
                    )
                }
            }
            return best
        }

        internal fun buildSearchQuery(title: String, artist: String): String {
            val cleanTitle = title.replace(FEAT_BRACKET_REGEX, "").trim()
            val primaryArtist = artist.substringBefore(",").substringBefore("·").trim()
            return "$cleanTitle $primaryArtist".trim()
        }

        internal fun normalizeRaw(raw: String): String {
            val decomposed = Normalizer.normalize(raw.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            return DIACRITICS_REGEX.replace(decomposed, "")
                .replace(NON_ALNUM_REGEX, " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        internal fun normalizeCoreTitle(raw: String): String {
            val stripped = raw
                .replace(FEAT_BRACKET_REGEX, "")
                .replace(FEAT_INLINE_REGEX, "")
            return normalizeRaw(stripped)
        }
    }

    fun getCachedVideoIdImmediate(spotifyTrackId: String?): String? =
        spotifyTrackId?.takeIf { it.isNotBlank() }?.let { memoryCache[it] }

    suspend fun resolveYouTubeVideoId(
        spotifyTrackId: String?,
        title: String,
        artist: String,
        durationMs: Long
    ): TrackMatchResult? = withContext(Dispatchers.IO) {
        val cacheKey = spotifyTrackId?.takeIf { it.isNotBlank() }
            ?: "meta_${normalizeCoreTitle(title)}_${normalizeRaw(artist.substringBefore(','))}"

        // 1. Check in-memory + Room persistent cache
        memoryCache[cacheKey]?.let { cachedVid ->
            return@withContext TrackMatchResult(
                youtubeVideoId = cachedVid,
                matchedTitle = title,
                matchedArtist = artist,
                matchedDurationMs = durationMs,
                score = 100.0
            )
        }
        val dbHit = runCatching { matchDao.getMatch(cacheKey) }.getOrNull()
        if (dbHit != null && dbHit.youtubeVideoId.length == 11) {
            memoryCache[cacheKey] = dbHit.youtubeVideoId
            return@withContext TrackMatchResult(
                youtubeVideoId = dbHit.youtubeVideoId,
                matchedTitle = dbHit.matchedTitle,
                matchedArtist = dbHit.matchedArtist,
                matchedDurationMs = dbHit.matchedDurationMs,
                score = dbHit.score
            )
        }

        // 2. Search YouTube Music Songs
        val query = buildSearchQuery(title, artist)
        val candidates = ytmClient.searchSongsForMatching(query)
        val winner = rankBestCandidate(title, artist, durationMs, candidates) ?: return@withContext null

        // 3. Persist mapping in RAM + Room
        memoryCache[cacheKey] = winner.youtubeVideoId
        runCatching {
            matchDao.upsert(
                SpotifyTrackMatchEntity(
                    spotifyTrackId = cacheKey,
                    youtubeVideoId = winner.youtubeVideoId,
                    matchedTitle = winner.matchedTitle,
                    matchedArtist = winner.matchedArtist,
                    matchedDurationMs = winner.matchedDurationMs,
                    score = winner.score,
                    cachedAtMs = System.currentTimeMillis()
                )
            )
        }
        winner
    }
}
