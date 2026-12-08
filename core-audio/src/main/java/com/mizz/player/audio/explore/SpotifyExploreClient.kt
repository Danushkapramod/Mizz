package com.mizz.player.audio.explore

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.regex.Pattern
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton

data class ResolvedSpotifyUrlResult(
    val kind: String, // "track", "album", "playlist", "artist"
    val spotifyId: String,
    val canonicalUrl: String,
    val page: ExploreDetailPage
)

/**
 * 100% Keyless Spotify Discovery Client (zero API keys, zero Client Secret, zero user login):
 * 1. Primary: Public Spotify Embed pages (`open.spotify.com/embed/{playlist|album|track|artist}/{id}`)
 *    parsing embedded `__NEXT_DATA__` JSON + `open.spotify.com/oembed` for high-res square artwork.
 * 2. Live Public Charts & Genres: Dynamically loads official Spotify chart, flagship & genre public
 *    playlists concurrently (*Top 50 - Global*, *Viral 50 - Global*, *Today's Top Hits*, *New Music Friday*,
 *    *Pop Rising*, *RapCaviar*, *Chill Hits*, *Lo-Fi Beats*, *Acoustic*, *Electronic*, *Rock*, *Jazz*, *R&B*).
 * 3. Direct Spotify URL & Mobile Short-Link Resolver: Automatically follows redirects on `spotify.link/...`
 *    and resolves track/album/playlist metadata for direct streaming in the Stream tab.
 * 4. Automatic Keyless Fallback: Supplements/falls back cleanly to Deezer's public keyless API
 *    (`api.deezer.com`) and iTunes Search API (`itunes.apple.com/search`) so Explore and Search never fail.
 */
@Singleton
class SpotifyExploreClient @Inject constructor() {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"

        private val NEXT_DATA_PATTERN = Pattern.compile(
            "<script[^>]*id=[\"']__NEXT_DATA__[\"'][^>]*>(.*?)</script>",
            Pattern.DOTALL or Pattern.CASE_INSENSITIVE
        )
        private val SPOTIFY_URL_PATTERN = Pattern.compile(
            "(?:open\\.spotify\\.com(?:/intl-[a-z]{2})?(?:/embed)?/|spotify:)(track|album|playlist|artist)[/:]([a-zA-Z0-9]{22})"
        )

        private data class CuratedSpotifyPlaylist(
            val id: String,
            val fallbackTitle: String,
            val fallbackSubtitle: String,
            val isChart: Boolean
        )

        // Expanded official public Spotify charts, flagship & genre playlists loaded concurrently
        private val CURATED_SPOTIFY_PLAYLISTS = listOf(
            // Global & Viral Charts
            CuratedSpotifyPlaylist("37i9dQZEVXbMDoHDwVN2tF", "Top 50 - Global", "Spotify Official Chart", isChart = true),
            CuratedSpotifyPlaylist("37i9dQZEVXbLiRSasKsNU9", "Viral 50 - Global", "Spotify Viral Chart", isChart = true),
            CuratedSpotifyPlaylist("37i9dQZF1DXcBWIGoYBM5M", "Today's Top Hits", "Spotify Flagship", isChart = true),
            CuratedSpotifyPlaylist("37i9dQZF1DX4JAvHpjipBk", "New Music Friday", "Fresh Releases", isChart = true),
            CuratedSpotifyPlaylist("37i9dQZEVXbLRQDuF5jeBp", "Top 50 - USA", "Spotify Official Chart", isChart = true),
            CuratedSpotifyPlaylist("37i9dQZF1DX2L0iB23Enbq", "Viral Hits", "Trending Worldwide", isChart = true),
            // Curated & Genre Playlists (Pop, Hip-Hop, Chill, Lo-Fi, Acoustic, Electronic, Rock, R&B, Jazz)
            CuratedSpotifyPlaylist("37i9dQZF1DWUa8ZRTfalHk", "Pop Rising", "Pop", isChart = false),
            CuratedSpotifyPlaylist("37i9dQZF1DX0XUsuxWHRQd", "RapCaviar", "Hip-Hop & Rap", isChart = false),
            CuratedSpotifyPlaylist("37i9dQZF1DX4WYpdgoIcn6", "Chill Hits", "Chill", isChart = false),
            CuratedSpotifyPlaylist("37i9dQZF1DWWQRwui0ExPn", "lofi beats", "Lo-Fi & Focus", isChart = false),
            CuratedSpotifyPlaylist("37i9dQZF1DX1gRalH1mWrP", "Acoustic Hits", "Acoustic", isChart = false),
            CuratedSpotifyPlaylist("37i9dQZF1DX4dyzvuaRJ0n", "mint", "Electronic & Dance", isChart = false),
            CuratedSpotifyPlaylist("37i9dQZF1DWXRqgorJj26U", "Rock Classics", "Rock", isChart = false),
            CuratedSpotifyPlaylist("37i9dQZF1DX4SBhb3fqCJd", "Are & Be", "R&B", isChart = false),
            CuratedSpotifyPlaylist("37i9dQZF1DX0SM0LYsmbMT", "Jazz Vibes", "Jazz", isChart = false),
            CuratedSpotifyPlaylist("37i9dQZF1DX5Ejj0EkURtP", "All Out 2010s", "Decades", isChart = false)
        )
    }

    fun isSpotifyUrl(rawUrl: String): Boolean {
        val lower = rawUrl.trim().lowercase(Locale.ROOT)
        return lower.contains("open.spotify.com/") ||
            lower.contains("spotify.link/") ||
            lower.contains("spotify.app.link/") ||
            lower.startsWith("spotify:track:") ||
            lower.startsWith("spotify:album:") ||
            lower.startsWith("spotify:playlist:")
    }

    /**
     * Resolves any public Spotify track, album, playlist, or shortened `spotify.link` URL
     * completely keylessly for direct playback/preview in the Stream tab.
     */
    suspend fun resolveSpotifyUrl(
        rawUrl: String,
        onLog: (String, String) -> Unit = { _, _ -> }
    ): ResolvedSpotifyUrlResult? = withContext(Dispatchers.IO) {
        var effectiveUrl = rawUrl.trim()
        if (effectiveUrl.lowercase(Locale.ROOT).contains("spotify.link/") ||
            effectiveUrl.lowercase(Locale.ROOT).contains("spotify.app.link/")
        ) {
            onLog("SPOTIFY", "Following mobile share link redirect...")
            val expanded = followRedirectsToCanonicalUrl(effectiveUrl)
            if (!expanded.isNullOrBlank()) {
                effectiveUrl = expanded
                onLog("SPOTIFY", "Resolved redirect -> ${expanded.substringBefore('?')}")
            }
        }

        val parsed = parseSpotifyLinkParts(effectiveUrl)
        if (parsed == null) {
            onLog("ERROR", "Unrecognized Spotify URL. Paste a public track, album, or playlist link.")
            return@withContext null
        }

        val (kind, id) = parsed
        val canonicalUrl = "https://open.spotify.com/$kind/$id"
        onLog("SPOTIFY", "Fetching public Spotify $kind metadata ($id)...")

        val detailType = when (kind) {
            "album" -> ExploreDetailType.ALBUM
            "artist" -> ExploreDetailType.ARTIST
            else -> ExploreDetailType.PLAYLIST
        }
        val page = fetchSpotifyEmbedDetail(
            type = detailType,
            spotifyId = id,
            embedSegmentOverride = kind
        )
        if (page == null || page.tracks.isEmpty()) {
            onLog("ERROR", "Could not load Spotify $kind (make sure the link is public).")
            return@withContext null
        }

        val label = when (kind) {
            "track" -> "Resolved track \"${page.tracks.first().title}\" by ${page.tracks.first().artist}"
            "album" -> "Resolved album \"${page.title}\" (${page.tracks.size} tracks)"
            else -> "Resolved playlist \"${page.title}\" (${page.tracks.size} tracks)"
        }
        onLog("SPOTIFY", label)
        ResolvedSpotifyUrlResult(
            kind = kind,
            spotifyId = id,
            canonicalUrl = canonicalUrl,
            page = page
        )
    }

    internal fun parseSpotifyLinkParts(rawUrl: String): Pair<String, String>? {
        val m = SPOTIFY_URL_PATTERN.matcher(rawUrl.trim())
        if (!m.find()) return null
        val kind = m.group(1)?.lowercase(Locale.ROOT).orEmpty()
        val id = m.group(2).orEmpty()
        return if (kind.isNotBlank() && id.length == 22) kind to id else null
    }

    private fun followRedirectsToCanonicalUrl(shortUrl: String): String? {
        var current = shortUrl
        for (hop in 0..6) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(current).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 7000
                    readTimeout = 7000
                    setRequestProperty("User-Agent", USER_AGENT)
                }
                val code = conn.responseCode
                val location = conn.getHeaderField("Location")
                if (code in 300..399 && !location.isNullOrBlank()) {
                    current = URL(URL(current), location).toString()
                    if (SPOTIFY_URL_PATTERN.matcher(current).find()) {
                        return current
                    }
                    continue
                }
                // Some share pages include the canonical URL inside the HTML meta refresh/og:url
                if (code in 200..299) {
                    val html = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                    val m = SPOTIFY_URL_PATTERN.matcher(html)
                    if (m.find()) {
                        return "https://open.spotify.com/${m.group(1)}/${m.group(2)}"
                    }
                }
                return current
            } catch (_: Exception) {
                return current
            } finally {
                conn?.disconnect()
            }
        }
        return current
    }

    suspend fun fetchExploreHome(): ExploreHomeFeed? = withContext(Dispatchers.IO) {
        coroutineScope {
            // 1. Concurrently fetch official Spotify public embed playlists + global & genre keyless charts
            val spotifyPlaylistJobs = CURATED_SPOTIFY_PLAYLISTS.map { curated ->
                async {
                    val page = fetchSpotifyEmbedDetail(ExploreDetailType.PLAYLIST, curated.id)
                    curated to page
                }
            }
            val globalChartDeferred = async { fetchDeezerChartFeed(genreId = 0, limit = 35) }
            val popChartDeferred = async { fetchDeezerChartFeed(genreId = 132, limit = 15) }
            val hipHopChartDeferred = async { fetchDeezerChartFeed(genreId = 116, limit = 15) }
            val electronicChartDeferred = async { fetchDeezerChartFeed(genreId = 106, limit = 15) }

            val spotifyPages = spotifyPlaylistJobs.awaitAll()
            val globalChart = globalChartDeferred.await()
            val genreCharts = listOfNotNull(
                popChartDeferred.await(),
                hipHopChartDeferred.await(),
                electronicChartDeferred.await()
            )

            val trendingSongs = mutableListOf<ExploreTrack>()
            val seenSongKeys = hashSetOf<String>()
            val chartPlaylists = mutableListOf<ExploreCollection>()
            val genrePlaylists = mutableListOf<ExploreCollection>()
            val seenPlaylistIds = hashSetOf<String>()
            val albums = mutableListOf<ExploreCollection>()
            val genreAlbums = mutableListOf<ExploreCollection>()
            val seenAlbumIds = hashSetOf<String>()
            val artists = mutableListOf<ExploreArtistSummary>()
            val seenArtistIds = hashSetOf<String>()

            // Populate Trending Songs from live official Spotify charts first (Top 50 Global + Today's Top Hits)
            for ((curated, page) in spotifyPages) {
                if (!curated.isChart || page == null || page.tracks.isEmpty()) continue
                for (tr in page.tracks) {
                    if (trendingSongs.size >= 35) break
                    val dedup = "${tr.title.lowercase(Locale.ROOT)}|${tr.artist.substringBefore(",").lowercase(Locale.ROOT)}"
                    if (seenSongKeys.add(dedup)) {
                        trendingSongs += tr
                    }
                }
                if (trendingSongs.size >= 35) break
            }

            // Populate Global Charts vs Curated Genre Playlists from live Spotify embeds
            for ((curated, page) in spotifyPages) {
                if (page != null && page.tracks.isNotEmpty()) {
                    val spId = "sp_${curated.id}"
                    if (seenPlaylistIds.add(spId)) {
                        val col = ExploreCollection(
                            id = spId,
                            source = ExploreSource.SPOTIFY,
                            type = ExploreDetailType.PLAYLIST,
                            title = page.title.ifBlank { curated.fallbackTitle },
                            subtitle = page.subtitle.ifBlank { curated.fallbackSubtitle },
                            artworkUrl = page.artworkUrl,
                            trackCountLabel = "${page.tracks.size} tracks",
                            sourceUrl = "https://open.spotify.com/playlist/${curated.id}"
                        )
                        if (curated.isChart) chartPlaylists += col else genrePlaylists += col
                    }
                }
            }

            // Enrich with Global & Genre live keyless charts (albums, playlists, artists, and fallback songs)
            var usedFallback = false
            if (globalChart != null) {
                if (trendingSongs.size < 25) {
                    usedFallback = trendingSongs.isEmpty()
                    for (tr in globalChart.trendingSongs) {
                        if (trendingSongs.size >= 35) break
                        val dedup = "${tr.title.lowercase(Locale.ROOT)}|${tr.artist.substringBefore(",").lowercase(Locale.ROOT)}"
                        if (seenSongKeys.add(dedup)) {
                            trendingSongs += tr
                        }
                    }
                }
                for (pl in globalChart.trendingPlaylists) {
                    if (seenPlaylistIds.add(pl.id)) {
                        if (chartPlaylists.size < 14) chartPlaylists += pl else genrePlaylists += pl
                    }
                }
                for (al in globalChart.newAndTopAlbums) {
                    if (seenAlbumIds.add(al.id)) {
                        albums += al
                    }
                }
                for (ar in globalChart.featuredArtists) {
                    if (seenArtistIds.add(ar.id)) {
                        artists += ar
                    }
                }
            }

            for (gChart in genreCharts) {
                for (pl in gChart.trendingPlaylists) {
                    if (seenPlaylistIds.add(pl.id)) {
                        genrePlaylists += pl
                    }
                }
                for (al in gChart.newAndTopAlbums) {
                    if (seenAlbumIds.add(al.id)) {
                        if (albums.size < 16) albums += al else genreAlbums += al
                    }
                }
                for (ar in gChart.featuredArtists) {
                    if (seenArtistIds.add(ar.id)) {
                        artists += ar
                    }
                }
            }

            if (trendingSongs.isEmpty() && chartPlaylists.isEmpty() && genrePlaylists.isEmpty() && albums.isEmpty()) {
                return@coroutineScope null
            }

            val extraShelves = buildList {
                if (genrePlaylists.isNotEmpty()) {
                    add(
                        ExploreFeedShelf(
                            id = "sp_curated_genres",
                            title = "Curated & Genre Playlists",
                            collections = genrePlaylists.take(20)
                        )
                    )
                }
                if (genreAlbums.isNotEmpty()) {
                    add(
                        ExploreFeedShelf(
                            id = "sp_genre_albums",
                            title = "Popular Genre Albums",
                            collections = genreAlbums.take(18)
                        )
                    )
                }
            }

            ExploreHomeFeed(
                source = ExploreSource.SPOTIFY,
                trendingSongs = trendingSongs.take(35).mapIndexed { idx, t -> t.copy(rank = idx + 1) },
                trendingPlaylists = chartPlaylists.take(18),
                newAndTopAlbums = albums.take(18),
                extraShelves = extraShelves,
                featuredArtists = artists.take(16),
                fetchedAtMs = System.currentTimeMillis(),
                isFromFallback = usedFallback
            )
        }
    }

    suspend fun search(
        query: String,
        category: ExploreSearchCategory = ExploreSearchCategory.ALL
    ): ExploreSearchResult? = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            return@withContext ExploreSearchResult(ExploreSource.SPOTIFY, clean, category)
        }

        // 1. Direct Spotify URL pasting support (`open.spotify.com/track|album|playlist|artist/{id}`)
        val urlMatch = SPOTIFY_URL_PATTERN.matcher(clean)
        if (urlMatch.find()) {
            val kind = urlMatch.group(1).orEmpty().lowercase(Locale.ROOT)
            val id = urlMatch.group(2).orEmpty()
            return@withContext resolveDirectSpotifyUrlAsSearch(kind, id, clean, category)
        }

        // 2. Primary keyless catalog search via Deezer Public API (zero API keys, full track/album/playlist/artist support)
        val deezerResult = searchDeezerCatalog(clean, category)
        if (deezerResult != null && !deezerResult.isEmpty) {
            return@withContext deezerResult
        }

        // 3. Secondary keyless fallback via iTunes Search API
        searchItunesCatalog(clean, category)
    }

    suspend fun fetchDetail(
        type: ExploreDetailType,
        rawId: String
    ): ExploreDetailPage? = withContext(Dispatchers.IO) {
        val clean = rawId.trim()
        return@withContext when {
            clean.startsWith("dz_") -> fetchDeezerDetail(type, clean.removePrefix("dz_"))
            clean.startsWith("it_") -> fetchItunesAlbumDetail(clean.removePrefix("it_"))
            clean.startsWith("sp_") -> fetchSpotifyEmbedDetail(type, clean.removePrefix("sp_"))
            else -> fetchSpotifyEmbedDetail(type, clean)
        }
    }

    private suspend fun resolveDirectSpotifyUrlAsSearch(
        kind: String,
        id: String,
        rawQuery: String,
        category: ExploreSearchCategory
    ): ExploreSearchResult {
        return when (kind) {
            "track" -> {
                val page = fetchSpotifyEmbedDetail(ExploreDetailType.ALBUM, id, embedSegmentOverride = "track")
                val track = page?.tracks?.firstOrNull()
                ExploreSearchResult(
                    source = ExploreSource.SPOTIFY,
                    query = rawQuery,
                    category = category,
                    songs = listOfNotNull(track)
                )
            }
            "album" -> {
                val page = fetchSpotifyEmbedDetail(ExploreDetailType.ALBUM, id)
                val col = page?.let {
                    ExploreCollection(
                        id = "sp_$id",
                        source = ExploreSource.SPOTIFY,
                        type = ExploreDetailType.ALBUM,
                        title = it.title,
                        subtitle = it.subtitle,
                        artworkUrl = it.artworkUrl,
                        year = it.year,
                        trackCountLabel = "${it.tracks.size} tracks",
                        sourceUrl = "https://open.spotify.com/album/$id"
                    )
                }
                ExploreSearchResult(
                    source = ExploreSource.SPOTIFY,
                    query = rawQuery,
                    category = category,
                    songs = page?.tracks.orEmpty(),
                    albums = listOfNotNull(col)
                )
            }
            "playlist" -> {
                val page = fetchSpotifyEmbedDetail(ExploreDetailType.PLAYLIST, id)
                val col = page?.let {
                    ExploreCollection(
                        id = "sp_$id",
                        source = ExploreSource.SPOTIFY,
                        type = ExploreDetailType.PLAYLIST,
                        title = it.title,
                        subtitle = it.subtitle,
                        artworkUrl = it.artworkUrl,
                        trackCountLabel = "${it.tracks.size} tracks",
                        sourceUrl = "https://open.spotify.com/playlist/$id"
                    )
                }
                ExploreSearchResult(
                    source = ExploreSource.SPOTIFY,
                    query = rawQuery,
                    category = category,
                    songs = page?.tracks.orEmpty(),
                    playlists = listOfNotNull(col)
                )
            }
            "artist" -> {
                val page = fetchSpotifyEmbedDetail(ExploreDetailType.ARTIST, id)
                val artist = page?.let {
                    ExploreArtistSummary(
                        id = "sp_$id",
                        source = ExploreSource.SPOTIFY,
                        name = it.title,
                        subtitle = it.subtitle.ifBlank { "Artist" },
                        artworkUrl = it.artworkUrl,
                        sourceUrl = "https://open.spotify.com/artist/$id"
                    )
                }
                ExploreSearchResult(
                    source = ExploreSource.SPOTIFY,
                    query = rawQuery,
                    category = category,
                    songs = page?.tracks.orEmpty(),
                    artists = listOfNotNull(artist)
                )
            }
            else -> ExploreSearchResult(ExploreSource.SPOTIFY, rawQuery, category)
        }
    }

    // -------------------------------------------------------------------------
    // Tier 1: Spotify Public Embed (`open.spotify.com/embed/...`) + oEmbed
    // -------------------------------------------------------------------------

    private fun fetchSpotifyEmbedDetail(
        type: ExploreDetailType,
        spotifyId: String,
        embedSegmentOverride: String? = null
    ): ExploreDetailPage? {
        val segment = embedSegmentOverride ?: type.routeSegment
        val embedUrl = "https://open.spotify.com/embed/$segment/$spotifyId"
        val html = httpGetString(embedUrl) ?: return null
        val page = parseSpotifyEmbedHtml(html, type, spotifyId) ?: return null

        // If embed HTML didn't include a cover URL, fetch from public Spotify oEmbed endpoint
        if (page.artworkUrl.isBlank()) {
            val oembedUrl = "https://open.spotify.com/oembed?url=" +
                URLEncoder.encode("https://open.spotify.com/$segment/$spotifyId", "UTF-8")
            val oembedRaw = httpGetString(oembedUrl)
            val thumb = oembedRaw?.let { raw ->
                runCatching { json.parseToJsonElement(raw).asObj()?.str("thumbnail_url") }.getOrNull()
            }.orEmpty()
            if (thumb.isNotBlank()) {
                return page.copy(
                    artworkUrl = thumb,
                    tracks = page.tracks.map { t -> if (t.artworkUrl.isBlank()) t.copy(artworkUrl = thumb) else t }
                )
            }
        }
        return page
    }

    /**
     * Pure parser for Spotify's public `/embed/` HTML containing `<script id="__NEXT_DATA__">`.
     * Directly unit-tested on JVM.
     */
    internal fun parseSpotifyEmbedHtml(
        html: String,
        type: ExploreDetailType,
        spotifyId: String
    ): ExploreDetailPage? {
        val m = NEXT_DATA_PATTERN.matcher(html)
        if (!m.find()) return null
        val nextDataJson = m.group(1)?.trim().orEmpty()
        if (nextDataJson.isBlank()) return null
        return parseSpotifyNextDataJson(nextDataJson, type, spotifyId)
    }

    internal fun parseSpotifyNextDataJson(
        nextDataJson: String,
        type: ExploreDetailType,
        spotifyId: String
    ): ExploreDetailPage? {
        val root = runCatching { json.parseToJsonElement(nextDataJson).asObj() }.getOrNull() ?: return null
        val entity = root.obj("props")
            ?.obj("pageProps")
            ?.obj("state")
            ?.obj("data")
            ?.obj("entity")
            ?: return null

        val entityType = entity.str("type").lowercase(Locale.ROOT)
        val title = entity.str("name").ifBlank { entity.str("title") }
        val subtitle = entity.str("subtitle")
            .ifBlank {
                entity.arr("artists")?.mapNotNull { it.asObj()?.str("name")?.takeIf(String::isNotBlank) }
                    ?.joinToString(", ").orEmpty()
            }
            .ifBlank { entity.str("description") }
        val year = entity.obj("releaseDate")?.str("isoString")?.take(4).orEmpty()

        val coverUrl = extractSpotifyBestImage(
            entity.obj("visualIdentity")?.arr("image")
                ?: entity.obj("coverArt")?.arr("sources")
                ?: entity.arr("images")
        )

        val tracks = mutableListOf<ExploreTrack>()
        if (entityType == "track") {
            val tid = entity.str("id").ifBlank { spotifyId }
            val artists = entity.arr("artists")
                ?.mapNotNull { it.asObj()?.str("name")?.takeIf(String::isNotBlank) }
                ?.joinToString(", ")
                ?.ifBlank { subtitle }
                .orEmpty()
            val durMs = entity.long("duration")
            if (title.isNotBlank()) {
                tracks += ExploreTrack(
                    id = "sp_$tid",
                    source = ExploreSource.SPOTIFY,
                    title = title,
                    artist = artists.ifBlank { "Spotify Artist" },
                    album = title,
                    durationMs = durMs,
                    artworkUrl = coverUrl,
                    year = year,
                    spotifyTrackId = "sp_$tid",
                    explicit = entity.str("isExplicit").equals("true", true),
                    sourceUrl = "https://open.spotify.com/track/$tid"
                )
            }
        } else {
            val trackList = entity.arr("trackList").orEmpty()
            for (el in trackList) {
                val item = el.asObj() ?: continue
                val tTitle = item.str("title").ifBlank { item.str("name") }
                if (tTitle.isBlank()) continue
                val tArtist = item.str("subtitle")
                    .replace("\u00A0", " ")
                    .ifBlank { subtitle.ifBlank { "Spotify Artist" } }
                val uri = item.str("uri")
                val tid = uri.substringAfterLast(":").takeIf { it.length >= 16 }
                    ?: item.str("uid").takeIf { it.isNotBlank() }
                    ?: "${spotifyId}_${tracks.size}"
                val durMs = item.long("duration")
                val itemArt = extractSpotifyBestImage(item.arr("images"))
                    .ifBlank { coverUrl }

                tracks += ExploreTrack(
                    id = "sp_$tid",
                    source = ExploreSource.SPOTIFY,
                    title = tTitle,
                    artist = tArtist,
                    album = if (type == ExploreDetailType.ALBUM) title else title,
                    durationMs = durMs,
                    artworkUrl = itemArt,
                    year = year,
                    spotifyTrackId = "sp_$tid",
                    explicit = item.str("isExplicit").equals("true", true),
                    sourceUrl = if (uri.startsWith("spotify:track:")) {
                        "https://open.spotify.com/track/${uri.substringAfterLast(":")}"
                    } else {
                        "https://open.spotify.com/${type.routeSegment}/$spotifyId"
                    }
                )
            }
        }

        if (title.isBlank() && tracks.isEmpty()) return null
        return ExploreDetailPage(
            source = ExploreSource.SPOTIFY,
            type = type,
            id = "sp_$spotifyId",
            title = title.ifBlank { type.label },
            subtitle = subtitle,
            artworkUrl = coverUrl,
            year = year,
            sourceUrl = "https://open.spotify.com/${type.routeSegment}/$spotifyId",
            tracks = tracks
        )
    }

    private fun extractSpotifyBestImage(arr: JsonArray?): String {
        if (arr == null || arr.isEmpty()) return ""
        var bestUrl = ""
        var bestArea = -1L
        for (el in arr) {
            val obj = el.asObj() ?: continue
            val url = obj.str("url")
            if (url.isBlank()) continue
            val w = obj.long("maxWidth").takeIf { it > 0 } ?: obj.long("width")
            val h = obj.long("maxHeight").takeIf { it > 0 } ?: obj.long("height")
            val area = if (w > 0 && h > 0) w * h else 0L
            if (area >= bestArea || bestUrl.isBlank()) {
                bestArea = area
                bestUrl = url
            }
        }
        return bestUrl
    }

    // -------------------------------------------------------------------------
    // Tier 2 & 3: Keyless Deezer Public Catalog API (`api.deezer.com`)
    // -------------------------------------------------------------------------

    private fun fetchDeezerChartFeed(genreId: Int = 0, limit: Int = 35): ExploreHomeFeed? {
        val raw = httpGetString("https://api.deezer.com/chart/$genreId?limit=$limit") ?: return null
        return parseDeezerChartJson(raw)
    }

    internal fun parseDeezerChartJson(rawJson: String): ExploreHomeFeed? {
        val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return null
        val songs = root.obj("tracks")?.arr("data")?.mapIndexedNotNull { idx, el ->
            parseDeezerTrackObj(el.asObj(), rank = idx + 1)
        }.orEmpty()
        val playlists = root.obj("playlists")?.arr("data")?.mapNotNull { el ->
            parseDeezerPlaylistObj(el.asObj())
        }.orEmpty()
        val albums = root.obj("albums")?.arr("data")?.mapNotNull { el ->
            parseDeezerAlbumObj(el.asObj())
        }.orEmpty()
        val artists = root.obj("artists")?.arr("data")?.mapNotNull { el ->
            parseDeezerArtistObj(el.asObj())
        }.orEmpty()
        if (songs.isEmpty() && playlists.isEmpty() && albums.isEmpty() && artists.isEmpty()) return null
        return ExploreHomeFeed(
            source = ExploreSource.SPOTIFY,
            trendingSongs = songs,
            trendingPlaylists = playlists,
            newAndTopAlbums = albums,
            featuredArtists = artists,
            fetchedAtMs = System.currentTimeMillis(),
            isFromFallback = true
        )
    }

    private suspend fun searchDeezerCatalog(
        query: String,
        category: ExploreSearchCategory
    ): ExploreSearchResult? = coroutineScope {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val songsDef = if (category == ExploreSearchCategory.ALL || category == ExploreSearchCategory.SONGS) {
            async { httpGetString("https://api.deezer.com/search/track?q=$encoded&limit=20") }
        } else null
        val albumsDef = if (category == ExploreSearchCategory.ALL || category == ExploreSearchCategory.ALBUMS) {
            async { httpGetString("https://api.deezer.com/search/album?q=$encoded&limit=12") }
        } else null
        val playlistsDef = if (category == ExploreSearchCategory.ALL || category == ExploreSearchCategory.PLAYLISTS) {
            async { httpGetString("https://api.deezer.com/search/playlist?q=$encoded&limit=12") }
        } else null
        val artistsDef = if (category == ExploreSearchCategory.ALL || category == ExploreSearchCategory.ARTISTS) {
            async { httpGetString("https://api.deezer.com/search/artist?q=$encoded&limit=10") }
        } else null

        val songsRaw = songsDef?.await()
        val albumsRaw = albumsDef?.await()
        val playlistsRaw = playlistsDef?.await()
        val artistsRaw = artistsDef?.await()

        if (songsRaw == null && albumsRaw == null && playlistsRaw == null && artistsRaw == null) {
            return@coroutineScope null
        }

        val songs = songsRaw?.let { parseDeezerDataArray(it) { o -> parseDeezerTrackObj(o) } }.orEmpty()
        val albums = albumsRaw?.let { parseDeezerDataArray(it) { o -> parseDeezerAlbumObj(o) } }.orEmpty()
        val playlists = playlistsRaw?.let { parseDeezerDataArray(it) { o -> parseDeezerPlaylistObj(o) } }.orEmpty()
        val artists = artistsRaw?.let { parseDeezerDataArray(it) { o -> parseDeezerArtistObj(o) } }.orEmpty()

        ExploreSearchResult(
            source = ExploreSource.SPOTIFY,
            query = query,
            category = category,
            songs = songs,
            albums = albums,
            playlists = playlists,
            artists = artists,
            isFromFallback = true
        )
    }

    private suspend fun fetchDeezerDetail(
        type: ExploreDetailType,
        deezerId: String
    ): ExploreDetailPage? = coroutineScope {
        when (type) {
            ExploreDetailType.ALBUM -> {
                val raw = httpGetString("https://api.deezer.com/album/$deezerId") ?: return@coroutineScope null
                val root = runCatching { json.parseToJsonElement(raw).asObj() }.getOrNull() ?: return@coroutineScope null
                val title = root.str("title")
                if (title.isBlank()) return@coroutineScope null
                val artist = root.obj("artist")?.str("name").orEmpty()
                val year = root.str("release_date").take(4)
                val cover = root.str("cover_xl").ifBlank { root.str("cover_big").ifBlank { root.str("cover_medium") } }
                val tracks = root.obj("tracks")?.arr("data")?.mapNotNull { el ->
                    parseDeezerTrackObj(el.asObj(), fallbackAlbum = title, fallbackCover = cover, fallbackYear = year)
                }.orEmpty()
                ExploreDetailPage(
                    source = ExploreSource.SPOTIFY,
                    type = ExploreDetailType.ALBUM,
                    id = "dz_$deezerId",
                    title = title,
                    subtitle = listOf(artist, year).filter { it.isNotBlank() }.joinToString(" · "),
                    artworkUrl = cover,
                    year = year,
                    sourceUrl = root.str("link"),
                    tracks = tracks
                )
            }
            ExploreDetailType.PLAYLIST -> {
                val raw = httpGetString("https://api.deezer.com/playlist/$deezerId") ?: return@coroutineScope null
                val root = runCatching { json.parseToJsonElement(raw).asObj() }.getOrNull() ?: return@coroutineScope null
                val title = root.str("title")
                if (title.isBlank()) return@coroutineScope null
                val creator = root.obj("user")?.str("name").orEmpty()
                val cover = root.str("picture_xl").ifBlank { root.str("picture_big").ifBlank { root.str("picture_medium") } }
                val tracks = root.obj("tracks")?.arr("data")?.mapNotNull { el ->
                    parseDeezerTrackObj(el.asObj(), fallbackAlbum = title, fallbackCover = cover)
                }.orEmpty()
                ExploreDetailPage(
                    source = ExploreSource.SPOTIFY,
                    type = ExploreDetailType.PLAYLIST,
                    id = "dz_$deezerId",
                    title = title,
                    subtitle = creator.ifBlank { "Curated Playlist" },
                    artworkUrl = cover,
                    sourceUrl = root.str("link"),
                    tracks = tracks
                )
            }
            ExploreDetailType.ARTIST -> {
                val infoDef = async { httpGetString("https://api.deezer.com/artist/$deezerId") }
                val topDef = async { httpGetString("https://api.deezer.com/artist/$deezerId/top?limit=25") }
                val albumsDef = async { httpGetString("https://api.deezer.com/artist/$deezerId/albums?limit=20") }

                val infoRaw = infoDef.await() ?: return@coroutineScope null
                val info = runCatching { json.parseToJsonElement(infoRaw).asObj() }.getOrNull() ?: return@coroutineScope null
                val name = info.str("name")
                if (name.isBlank()) return@coroutineScope null
                val art = info.str("picture_xl").ifBlank { info.str("picture_big").ifBlank { info.str("picture_medium") } }
                val fans = info.long("nb_fan")
                val topTracks = topDef.await()?.let { raw ->
                    parseDeezerDataArray(raw) { o -> parseDeezerTrackObj(o, fallbackCover = art) }
                }.orEmpty()
                val allReleases = albumsDef.await()?.let { raw ->
                    parseDeezerDataArray(raw) { o ->
                        val rel = parseDeezerAlbumObj(o, fallbackArtist = name) ?: return@parseDeezerDataArray null
                        val recType = o.str("record_type").lowercase(Locale.ROOT)
                        recType to rel
                    }
                }.orEmpty()
                val albums = allReleases.filter { it.first != "single" && it.first != "ep" }.map { it.second }
                val singles = allReleases.filter { it.first == "single" || it.first == "ep" }.map { it.second }

                ExploreDetailPage(
                    source = ExploreSource.SPOTIFY,
                    type = ExploreDetailType.ARTIST,
                    id = "dz_$deezerId",
                    title = name,
                    subtitle = if (fans > 0) "${formatCompactCount(fans)} fans" else "Artist",
                    artworkUrl = art,
                    sourceUrl = info.str("link"),
                    tracks = topTracks,
                    albums = albums,
                    singles = singles
                )
            }
        }
    }

    private fun <T> parseDeezerDataArray(rawJson: String, mapper: (JsonObject) -> T?): List<T> {
        val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return emptyList()
        return root.arr("data")?.mapNotNull { el -> el.asObj()?.let(mapper) }.orEmpty()
    }

    private fun parseDeezerTrackObj(
        obj: JsonObject?,
        rank: Int? = null,
        fallbackAlbum: String = "",
        fallbackCover: String = "",
        fallbackYear: String = ""
    ): ExploreTrack? {
        if (obj == null) return null
        val id = obj.str("id").ifBlank { return null }
        val title = obj.str("title").ifBlank { return null }
        val artist = obj.obj("artist")?.str("name").orEmpty().ifBlank { "Unknown Artist" }
        val albumObj = obj.obj("album")
        val album = albumObj?.str("title").orEmpty().ifBlank { fallbackAlbum }
        val cover = albumObj?.str("cover_xl").orEmpty()
            .ifBlank { albumObj?.str("cover_big").orEmpty() }
            .ifBlank { albumObj?.str("cover_medium").orEmpty() }
            .ifBlank { fallbackCover }
        val durationMs = obj.long("duration") * 1000L
        return ExploreTrack(
            id = "dz_$id",
            source = ExploreSource.SPOTIFY,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            artworkUrl = cover,
            year = fallbackYear,
            rank = rank,
            spotifyTrackId = "dz_$id",
            explicit = obj.str("explicit_lyrics").equals("true", true),
            sourceUrl = obj.str("link")
        )
    }

    private fun parseDeezerAlbumObj(obj: JsonObject?, fallbackArtist: String = ""): ExploreCollection? {
        if (obj == null) return null
        val id = obj.str("id").ifBlank { return null }
        val title = obj.str("title").ifBlank { return null }
        val artist = obj.obj("artist")?.str("name").orEmpty().ifBlank { fallbackArtist }
        val year = obj.str("release_date").take(4)
        val cover = obj.str("cover_xl").ifBlank { obj.str("cover_big").ifBlank { obj.str("cover_medium") } }
        val nbTracks = obj.long("nb_tracks")
        return ExploreCollection(
            id = "dz_$id",
            source = ExploreSource.SPOTIFY,
            type = ExploreDetailType.ALBUM,
            title = title,
            subtitle = artist,
            artworkUrl = cover,
            year = year,
            trackCountLabel = if (nbTracks > 0) "$nbTracks tracks" else "",
            sourceUrl = obj.str("link")
        )
    }

    private fun parseDeezerPlaylistObj(obj: JsonObject?): ExploreCollection? {
        if (obj == null) return null
        val id = obj.str("id").ifBlank { return null }
        val title = obj.str("title").ifBlank { return null }
        val creator = obj.obj("user")?.str("name").orEmpty()
        val cover = obj.str("picture_xl").ifBlank { obj.str("picture_big").ifBlank { obj.str("picture_medium") } }
        val nbTracks = obj.long("nb_tracks")
        return ExploreCollection(
            id = "dz_$id",
            source = ExploreSource.SPOTIFY,
            type = ExploreDetailType.PLAYLIST,
            title = title,
            subtitle = creator.ifBlank { "Public Playlist" },
            artworkUrl = cover,
            trackCountLabel = if (nbTracks > 0) "$nbTracks tracks" else "",
            sourceUrl = obj.str("link")
        )
    }

    private fun parseDeezerArtistObj(obj: JsonObject?): ExploreArtistSummary? {
        if (obj == null) return null
        val id = obj.str("id").ifBlank { return null }
        val name = obj.str("name").ifBlank { return null }
        val art = obj.str("picture_xl").ifBlank { obj.str("picture_big").ifBlank { obj.str("picture_medium") } }
        val fans = obj.long("nb_fan")
        return ExploreArtistSummary(
            id = "dz_$id",
            source = ExploreSource.SPOTIFY,
            name = name,
            subtitle = if (fans > 0) "${formatCompactCount(fans)} fans" else "Artist",
            artworkUrl = art,
            sourceUrl = obj.str("link")
        )
    }

    // -------------------------------------------------------------------------
    // Secondary Keyless Fallback: iTunes Search & Lookup API
    // -------------------------------------------------------------------------

    private fun searchItunesCatalog(
        query: String,
        category: ExploreSearchCategory
    ): ExploreSearchResult? {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val entity = when (category) {
            ExploreSearchCategory.ALBUMS -> "album"
            ExploreSearchCategory.ARTISTS -> "musicArtist"
            else -> "song"
        }
        val raw = httpGetString("https://itunes.apple.com/search?term=$encoded&media=music&entity=$entity&limit=20")
            ?: return null
        return parseItunesSearchJson(raw, query, category)
    }

    internal fun parseItunesSearchJson(
        rawJson: String,
        query: String,
        category: ExploreSearchCategory
    ): ExploreSearchResult {
        val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull()
            ?: return ExploreSearchResult(ExploreSource.SPOTIFY, query, category, isFromFallback = true)
        val results = root.arr("results").orEmpty()
        val songs = mutableListOf<ExploreTrack>()
        val albums = mutableListOf<ExploreCollection>()
        val seenAlbums = hashSetOf<String>()

        for (el in results) {
            val o = el.asObj() ?: continue
            val wrapper = o.str("wrapperType")
            val art = o.str("artworkUrl100").replace("100x100bb", "600x600bb")
            val year = o.str("releaseDate").take(4)

            if (wrapper == "track") {
                val trackId = o.str("trackId")
                val title = o.str("trackName")
                if (trackId.isNotBlank() && title.isNotBlank()) {
                    songs += ExploreTrack(
                        id = "it_$trackId",
                        source = ExploreSource.SPOTIFY,
                        title = title,
                        artist = o.str("artistName").ifBlank { "Unknown Artist" },
                        album = o.str("collectionName"),
                        durationMs = o.long("trackTimeMillis"),
                        artworkUrl = art,
                        year = year,
                        spotifyTrackId = "it_$trackId",
                        sourceUrl = o.str("trackViewUrl")
                    )
                }
            }
            val colId = o.str("collectionId")
            val colName = o.str("collectionName")
            if ((wrapper == "collection" || category == ExploreSearchCategory.ALL) &&
                colId.isNotBlank() && colName.isNotBlank() && seenAlbums.add(colId)
            ) {
                val cnt = o.long("trackCount")
                albums += ExploreCollection(
                    id = "it_$colId",
                    source = ExploreSource.SPOTIFY,
                    type = ExploreDetailType.ALBUM,
                    title = colName,
                    subtitle = o.str("artistName"),
                    artworkUrl = art,
                    year = year,
                    trackCountLabel = if (cnt > 0) "$cnt tracks" else "",
                    sourceUrl = o.str("collectionViewUrl")
                )
            }
        }

        return ExploreSearchResult(
            source = ExploreSource.SPOTIFY,
            query = query,
            category = category,
            songs = if (category == ExploreSearchCategory.ALBUMS) emptyList() else songs,
            albums = if (category == ExploreSearchCategory.SONGS) emptyList() else albums,
            isFromFallback = true
        )
    }

    private fun fetchItunesAlbumDetail(collectionId: String): ExploreDetailPage? {
        val raw = httpGetString("https://itunes.apple.com/lookup?id=$collectionId&entity=song") ?: return null
        val root = runCatching { json.parseToJsonElement(raw).asObj() }.getOrNull() ?: return null
        val results = root.arr("results").orEmpty()
        val albumHeader = results.firstOrNull { it.asObj()?.str("wrapperType") == "collection" }?.asObj()
            ?: return null
        val title = albumHeader.str("collectionName")
        val artist = albumHeader.str("artistName")
        val year = albumHeader.str("releaseDate").take(4)
        val art = albumHeader.str("artworkUrl100").replace("100x100bb", "600x600bb")
        val tracks = results.mapNotNull { el ->
            val o = el.asObj() ?: return@mapNotNull null
            if (o.str("wrapperType") != "track") return@mapNotNull null
            val tid = o.str("trackId").ifBlank { return@mapNotNull null }
            val tName = o.str("trackName").ifBlank { return@mapNotNull null }
            ExploreTrack(
                id = "it_$tid",
                source = ExploreSource.SPOTIFY,
                title = tName,
                artist = o.str("artistName").ifBlank { artist },
                album = title,
                durationMs = o.long("trackTimeMillis"),
                artworkUrl = o.str("artworkUrl100").replace("100x100bb", "600x600bb").ifBlank { art },
                year = year,
                spotifyTrackId = "it_$tid",
                sourceUrl = o.str("trackViewUrl")
            )
        }
        return ExploreDetailPage(
            source = ExploreSource.SPOTIFY,
            type = ExploreDetailType.ALBUM,
            id = "it_$collectionId",
            title = title,
            subtitle = listOf(artist, year).filter { it.isNotBlank() }.joinToString(" · "),
            artworkUrl = art,
            year = year,
            sourceUrl = albumHeader.str("collectionViewUrl"),
            tracks = tracks
        )
    }

    private fun httpGetString(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 8000
                readTimeout = 10000
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json, text/html;q=0.9, */*;q=0.8")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                setRequestProperty("Accept-Encoding", "gzip")
            }
            if (conn.responseCode in 200..299) {
                val stream = if ("gzip".equals(conn.contentEncoding, ignoreCase = true)) {
                    GZIPInputStream(conn.inputStream)
                } else {
                    conn.inputStream
                }
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else null
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun formatCompactCount(count: Long): String = when {
        count >= 1_000_000 -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
        count >= 1_000 -> String.format(Locale.US, "%.1fK", count / 1_000.0)
        else -> count.toString()
    }
}
