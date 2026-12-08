package com.mizz.player.audio.explore

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 100% keyless native YouTube Music InnerTube client (`music.youtube.com/youtubei/v1/` with `WEB_REMIX`).
 * Requires ZERO API keys and ZERO user login.
 * All JSON parsing uses `kotlinx.serialization.json` so parsers are cleanly unit-testable on JVM.
 */
@Singleton
class YouTubeMusicExploreClient @Inject constructor() {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    companion object {
        private const val BASE_URL = "https://music.youtube.com/youtubei/v1"
        private const val CLIENT_NAME = "WEB_REMIX"
        private const val CLIENT_NAME_ID = "67"
        private const val CLIENT_VERSION = "1.20250312.01.00"
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"

        // Standard YouTube Music WEB_REMIX search filter protobuf params
        private const val PARAMS_SONGS = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
        private const val PARAMS_ALBUMS = "EgWKAQIYAWoKEAkQBRAKEAMQBA%3D%3D"
        private const val PARAMS_PLAYLISTS = "EgeKAQQoAEABagoQAxAEEAoQCRAF"
        private const val PARAMS_FEATURED_PLAYLISTS = "EgeKAQQoADgBagwQDhAKEAMQBRAJEAQ%3D"
        private const val PARAMS_ARTISTS = "EgWKAQIgAWoKEAkQBRAKEAMQBA%3D%3D"

        private val DURATION_REGEX = Regex("^\\d{1,2}:\\d{2}(?::\\d{2})?$")
        private val YEAR_REGEX = Regex("\\b(19\\d{2}|20\\d{2})\\b")
        private val IMAGE_SIZE_REGEX = Regex("=w\\d+-h\\d+[^?\\s]*")
    }

    suspend fun fetchExploreHome(): ExploreHomeFeed? = withContext(Dispatchers.IO) {
        coroutineScope {
            val chartsDeferred = async { postBrowse("FEmusic_charts") }
            val exploreDeferred = async { postBrowse("FEmusic_explore") }
            val newAlbumsDeferred = async { postBrowse("FEmusic_new_releases_albums") }
            val homeDeferred = async { postBrowse("FEmusic_home") }

            val chartsJson = chartsDeferred.await()
            val exploreJson = exploreDeferred.await()
            val newAlbumsJson = newAlbumsDeferred.await()
            val homeJson = homeDeferred.await()

            if (exploreJson == null && chartsJson == null && homeJson == null && newAlbumsJson == null) {
                return@coroutineScope null
            }

            // Follow 1st continuation page of FEmusic_home in parallel if present for richer mood/featured shelves
            val homeContDeferred = async {
                val rootEl = homeJson?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
                val token = findContinuationToken(rootEl)
                if (!token.isNullOrBlank()) postContinuation(token) else null
            }
            val exploreContDeferred = async {
                val rootEl = exploreJson?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
                val token = findContinuationToken(rootEl)
                if (!token.isNullOrBlank()) postContinuation(token) else null
            }

            val homeContJson = homeContDeferred.await()
            val exploreContJson = exploreContDeferred.await()

            parseExploreHomeFeeds(
                exploreRaw = exploreJson,
                chartsRaw = chartsJson,
                homeRaw = homeJson,
                newAlbumsRaw = newAlbumsJson,
                extraRawPages = listOfNotNull(homeContJson, exploreContJson)
            )
        }
    }

    suspend fun search(
        query: String,
        category: ExploreSearchCategory = ExploreSearchCategory.ALL
    ): ExploreSearchResult? = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            return@withContext ExploreSearchResult(ExploreSource.YTM, clean, category)
        }

        val params = when (category) {
            ExploreSearchCategory.ALL -> null
            ExploreSearchCategory.SONGS -> PARAMS_SONGS
            ExploreSearchCategory.ALBUMS -> PARAMS_ALBUMS
            ExploreSearchCategory.PLAYLISTS -> PARAMS_PLAYLISTS
            ExploreSearchCategory.ARTISTS -> PARAMS_ARTISTS
        }
        val raw = postSearch(clean, params) ?: return@withContext null
        val parsed = parseSearchResponse(raw, clean, category)

        // If community playlists returned empty, also try featured playlists filter
        if (category == ExploreSearchCategory.PLAYLISTS && parsed.playlists.isEmpty()) {
            val featuredRaw = postSearch(clean, PARAMS_FEATURED_PLAYLISTS)
            if (featuredRaw != null) {
                return@withContext parseSearchResponse(featuredRaw, clean, category)
            }
        }
        parsed
    }

    suspend fun searchSongsForMatching(query: String): List<ExploreTrack> {
        val result = search(query, ExploreSearchCategory.SONGS)
        if (result != null && result.songs.isNotEmpty()) return result.songs
        // Fallback to unfiltered search if Songs filter returned nothing (e.g. niche/unofficial audio)
        return search(query, ExploreSearchCategory.ALL)?.songs.orEmpty()
    }

    suspend fun fetchDetail(
        type: ExploreDetailType,
        rawId: String
    ): ExploreDetailPage? = withContext(Dispatchers.IO) {
        val browseId = normalizeBrowseId(type, rawId)
        val firstRaw = postBrowse(browseId) ?: return@withContext null
        val page = parseDetailPageResponse(firstRaw, type, browseId) ?: return@withContext null

        // For playlists with >100 items, follow continuation tokens cleanly (up to 5 pages)
        if (type == ExploreDetailType.PLAYLIST) {
            val allTracks = page.tracks.toMutableList()
            val seenIds = allTracks.mapNotNull { it.youtubeVideoId }.toHashSet()
            val rootEl = runCatching { json.parseToJsonElement(firstRaw) }.getOrNull()
            var nextToken = findContinuationToken(rootEl)
            val seenTokens = hashSetOf<String>()
            var pagesFetched = 1
            while (!nextToken.isNullOrBlank() && seenTokens.add(nextToken) && pagesFetched < 5) {
                pagesFetched++
                val contRaw = postContinuation(nextToken) ?: break
                val contEl = runCatching { json.parseToJsonElement(contRaw) }.getOrNull() ?: break
                val before = allTracks.size
                collectTracksFromNode(
                    node = contEl,
                    defaultAlbum = page.title,
                    defaultArtwork = page.artworkUrl,
                    out = allTracks,
                    seenVideoIds = seenIds
                )
                if (allTracks.size == before) break
                nextToken = findContinuationToken(contEl)
            }
            return@withContext page.copy(tracks = allTracks)
        }

        // For Artist pages, if there is a "Top Songs" browse playlist ID and we got <=5 songs, optionally enrich
        if (type == ExploreDetailType.ARTIST && page.tracks.size <= 5) {
            val rootEl = runCatching { json.parseToJsonElement(firstRaw) }.getOrNull()
            val moreSongsBrowseId = findArtistTopSongsBrowseId(rootEl)
            if (!moreSongsBrowseId.isNullOrBlank()) {
                val moreRaw = postBrowse(moreSongsBrowseId)
                if (moreRaw != null) {
                    val moreDetail = parseDetailPageResponse(moreRaw, ExploreDetailType.PLAYLIST, moreSongsBrowseId)
                    if (moreDetail != null && moreDetail.tracks.size > page.tracks.size) {
                        return@withContext page.copy(tracks = moreDetail.tracks.take(25))
                    }
                }
            }
        }

        page
    }

    private fun normalizeBrowseId(type: ExploreDetailType, rawId: String): String {
        val clean = rawId.trim()
        return when (type) {
            ExploreDetailType.PLAYLIST -> when {
                clean.startsWith("VL") || clean.startsWith("MPREb_") -> clean
                else -> "VL$clean"
            }
            ExploreDetailType.ALBUM -> clean
            ExploreDetailType.ARTIST -> clean
        }
    }

    private fun buildContextJson(): JsonObject = buildJsonObject {
        put("client", buildJsonObject {
            put("clientName", CLIENT_NAME)
            put("clientVersion", CLIENT_VERSION)
            put("hl", "en")
            put("gl", "US")
        })
    }

    private fun postBrowse(browseId: String): String? {
        val payload = buildJsonObject {
            put("context", buildContextJson())
            put("browseId", browseId)
        }.toString()
        return postInnerTube("$BASE_URL/browse?prettyPrint=false", payload)
    }

    private fun postContinuation(token: String): String? {
        val payload = buildJsonObject {
            put("context", buildContextJson())
            put("continuation", token)
        }.toString()
        return postInnerTube("$BASE_URL/browse?prettyPrint=false", payload)
    }

    private fun postSearch(query: String, params: String?): String? {
        val payload = buildJsonObject {
            put("context", buildContextJson())
            put("query", query)
            if (!params.isNullOrBlank()) {
                put("params", params)
            }
        }.toString()
        return postInnerTube("$BASE_URL/search?prettyPrint=false", payload)
    }

    private fun postInnerTube(endpointUrl: String, payloadJson: String): String? {
        for (attempt in 1..2) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 9000
                    readTimeout = 11000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Accept-Encoding", "gzip")
                    setRequestProperty("User-Agent", USER_AGENT)
                    setRequestProperty("Origin", "https://music.youtube.com")
                    setRequestProperty("Referer", "https://music.youtube.com/")
                    setRequestProperty("X-YouTube-Client-Name", CLIENT_NAME_ID)
                    setRequestProperty("X-YouTube-Client-Version", CLIENT_VERSION)
                    setRequestProperty("Cookie", "CONSENT=YES+1; SOCS=CAI")
                }
                conn.outputStream.use { it.write(payloadJson.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode in 200..299) {
                    val rawStream = if ("gzip".equals(conn.contentEncoding, ignoreCase = true)) {
                        GZIPInputStream(conn.inputStream)
                    } else {
                        conn.inputStream
                    }
                    return BufferedReader(InputStreamReader(rawStream, Charsets.UTF_8)).use { it.readText() }
                }
            } catch (_: Exception) {
                if (attempt < 2) Thread.sleep(180)
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    // -------------------------------------------------------------------------
    // Pure JSON Parsers (100% JVM unit-testable)
    // -------------------------------------------------------------------------

    internal fun parseExploreHomeFeeds(
        exploreRaw: String?,
        chartsRaw: String?,
        homeRaw: String? = null,
        newAlbumsRaw: String? = null,
        extraRawPages: List<String> = emptyList()
    ): ExploreHomeFeed {
        val songs = mutableListOf<ExploreTrack>()
        val seenSongs = hashSetOf<String>()
        val playlists = mutableListOf<ExploreCollection>()
        val seenPlaylists = hashSetOf<String>()
        val albums = mutableListOf<ExploreCollection>()
        val seenAlbums = hashSetOf<String>()
        val artists = mutableListOf<ExploreArtistSummary>()
        val seenArtists = hashSetOf<String>()
        val moodPlaylists = mutableListOf<ExploreCollection>()

        // 1. Charts feed gives the cleanest ranked Top Trending Songs, Charts Playlists & Top Artists
        chartsRaw?.let { raw ->
            runCatching { json.parseToJsonElement(raw) }.getOrNull()?.let { root ->
                extractShelvesForHome(root, songs, seenSongs, playlists, seenPlaylists, albums, seenAlbums, artists, seenArtists)
            }
        }
        // 2. Explore feed gives New Albums & Singles + Trending songs/playlists
        exploreRaw?.let { raw ->
            runCatching { json.parseToJsonElement(raw) }.getOrNull()?.let { root ->
                extractShelvesForHome(root, songs, seenSongs, playlists, seenPlaylists, albums, seenAlbums, artists, seenArtists)
            }
        }
        // 3. Dedicated New Releases Albums page expands album depth cleanly
        newAlbumsRaw?.let { raw ->
            runCatching { json.parseToJsonElement(raw) }.getOrNull()?.let { root ->
                extractShelvesForHome(root, songs, seenSongs, playlists, seenPlaylists, albums, seenAlbums, artists, seenArtists)
            }
        }
        // 4. Home feed & continuations populate Featured & Mood Playlists + additional trending songs
        val extraSources = listOfNotNull(homeRaw) + extraRawPages
        for (raw in extraSources) {
            runCatching { json.parseToJsonElement(raw) }.getOrNull()?.let { root ->
                extractShelvesForHome(
                    root, songs, seenSongs, moodPlaylists, seenPlaylists, albums, seenAlbums, artists, seenArtists
                )
            }
        }

        // Fill primary playlists up to 20 first, then put remaining discovered playlists into Featured & Mood Playlists
        val primaryPlaylists = (playlists + moodPlaylists).take(20)
        val primaryIds = primaryPlaylists.map { it.id }.toSet()
        val secondaryPlaylists = (playlists + moodPlaylists).filter { it.id !in primaryIds }.take(20)

        val extraShelves = buildList {
            if (secondaryPlaylists.isNotEmpty()) {
                add(
                    ExploreFeedShelf(
                        id = "ytm_featured_mood",
                        title = "Featured & Mood Playlists",
                        collections = secondaryPlaylists
                    )
                )
            }
            if (albums.size > 16) {
                add(
                    ExploreFeedShelf(
                        id = "ytm_more_releases",
                        title = "More New Releases",
                        collections = albums.drop(16).take(16)
                    )
                )
            }
        }

        val rankedSongs = songs.take(35).mapIndexed { index, track ->
            track.copy(rank = track.rank ?: (index + 1))
        }
        return ExploreHomeFeed(
            source = ExploreSource.YTM,
            trendingSongs = rankedSongs,
            trendingPlaylists = primaryPlaylists,
            newAndTopAlbums = albums.take(16),
            extraShelves = extraShelves,
            featuredArtists = artists.take(16),
            fetchedAtMs = System.currentTimeMillis()
        )
    }

    private fun extractShelvesForHome(
        root: JsonElement,
        songs: MutableList<ExploreTrack>,
        seenSongs: MutableSet<String>,
        playlists: MutableList<ExploreCollection>,
        seenPlaylists: MutableSet<String>,
        albums: MutableList<ExploreCollection>,
        seenAlbums: MutableSet<String>,
        artists: MutableList<ExploreArtistSummary>,
        seenArtists: MutableSet<String>
    ) {
        val shelves = mutableListOf<Pair<String, JsonArray>>()
        collectShelves(root, shelves)

        for ((headerTitle, items) in shelves) {
            val hLower = headerTitle.lowercase(Locale.ROOT)
            val isAlbumsShelf = hLower.contains("album") || hLower.contains("single") || hLower.contains("new release")
            val isPlaylistShelf = hLower.contains("playlist") || hLower.contains("chart") || hLower.contains("mood") ||
                hLower.contains("featured") || hLower.contains("mix") || hLower.contains("trending")

            for (el in items) {
                val obj = el.asObj() ?: continue
                obj.obj("musicResponsiveListItemRenderer")?.let { renderer ->
                    val browseId = renderer.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId").orEmpty()
                    if (browseId.startsWith("UC") && seenArtists.add(browseId)) {
                        val name = flexColumnText(renderer, 0)
                        val sub = flexColumnText(renderer, 1)
                        val art = extractBestThumbnail(renderer.obj("thumbnail"))
                        if (name.isNotBlank()) {
                            artists += ExploreArtistSummary(
                                id = browseId,
                                source = ExploreSource.YTM,
                                name = name,
                                subtitle = sub,
                                artworkUrl = art,
                                sourceUrl = "https://music.youtube.com/channel/$browseId"
                            )
                        }
                    } else {
                        parseResponsiveTrack(renderer, defaultAlbum = headerTitle)?.let { tr ->
                            val vid = tr.youtubeVideoId
                            if (!vid.isNullOrBlank() && seenSongs.add(vid)) {
                                songs += tr
                            }
                        }
                    }
                }
                obj.obj("musicTwoRowItemRenderer")?.let { twoRow ->
                    val browseId = twoRow.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId").orEmpty()
                    val watchVid = twoRow.obj("navigationEndpoint")?.obj("watchEndpoint")?.str("videoId").orEmpty()
                    val title = twoRow.obj("title").runsText()
                    val subtitle = twoRow.obj("subtitle").runsText()
                    val art = extractBestThumbnail(twoRow.obj("thumbnailRenderer"))
                    if (title.isBlank()) return@let

                    when {
                        watchVid.length == 11 -> {
                            if (seenSongs.add(watchVid)) {
                                val parts = subtitle.split("·", "•").map { it.trim() }.filter { it.isNotBlank() }
                                val artist = parts.firstOrNull { !it.equals("Song", true) && !it.equals("Video", true) }
                                    ?: "YouTube Music"
                                songs += ExploreTrack(
                                    id = "ytm_$watchVid",
                                    source = ExploreSource.YTM,
                                    title = title,
                                    artist = artist,
                                    album = headerTitle,
                                    artworkUrl = art.ifBlank { "https://i.ytimg.com/vi/$watchVid/hqdefault.jpg" },
                                    youtubeVideoId = watchVid,
                                    sourceUrl = "https://music.youtube.com/watch?v=$watchVid"
                                )
                            }
                        }
                        browseId.startsWith("UC") -> {
                            if (seenArtists.add(browseId)) {
                                artists += ExploreArtistSummary(
                                    id = browseId,
                                    source = ExploreSource.YTM,
                                    name = title,
                                    subtitle = subtitle,
                                    artworkUrl = art,
                                    sourceUrl = "https://music.youtube.com/channel/$browseId"
                                )
                            }
                        }
                        browseId.startsWith("MPREb_") || (isAlbumsShelf && browseId.startsWith("OLAK5uy_")) -> {
                            if (seenAlbums.add(browseId)) {
                                val year = YEAR_REGEX.find(subtitle)?.value.orEmpty()
                                val cleanSub = subtitle.split("·", "•")
                                    .map { it.trim() }
                                    .filter { it.isNotBlank() && !it.equals("Album", true) && !it.equals("Single", true) && !it.equals("EP", true) && it != year }
                                    .joinToString(" · ")
                                albums += ExploreCollection(
                                    id = browseId,
                                    source = ExploreSource.YTM,
                                    type = ExploreDetailType.ALBUM,
                                    title = title,
                                    subtitle = cleanSub.ifBlank { subtitle },
                                    artworkUrl = art,
                                    year = year,
                                    sourceUrl = "https://music.youtube.com/browse/$browseId"
                                )
                            }
                        }
                        browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RDCLAK") ||
                            (isPlaylistShelf && browseId.startsWith("OLAK5uy_")) -> {
                            val normalizedId = if (browseId.startsWith("VL")) browseId else "VL$browseId"
                            if (seenPlaylists.add(normalizedId)) {
                                playlists += ExploreCollection(
                                    id = normalizedId,
                                    source = ExploreSource.YTM,
                                    type = ExploreDetailType.PLAYLIST,
                                    title = title,
                                    subtitle = subtitle,
                                    artworkUrl = art,
                                    trackCountLabel = extractTrackCountLabel(subtitle),
                                    sourceUrl = "https://music.youtube.com/playlist?list=${normalizedId.removePrefix("VL")}"
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    internal fun parseSearchResponse(
        rawJson: String,
        query: String,
        category: ExploreSearchCategory
    ): ExploreSearchResult {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull()
            ?: return ExploreSearchResult(ExploreSource.YTM, query, category)

        val songs = mutableListOf<ExploreTrack>()
        val albums = mutableListOf<ExploreCollection>()
        val playlists = mutableListOf<ExploreCollection>()
        val artists = mutableListOf<ExploreArtistSummary>()
        val seenSongs = hashSetOf<String>()
        val seenAlbums = hashSetOf<String>()
        val seenPlaylists = hashSetOf<String>()
        val seenArtists = hashSetOf<String>()

        // 1. Parse optional Top Result card (`musicCardShelfRenderer`)
        collectCardShelves(root).forEach { card ->
            val title = card.obj("title").runsText()
            val subtitle = card.obj("subtitle").runsText()
            val art = extractBestThumbnail(card.obj("thumbnail"))
            val nav = card.obj("title")?.arr("runs")?.firstOrNull()?.asObj()?.obj("navigationEndpoint")
                ?: card.obj("onTap")
            val vid = nav?.obj("watchEndpoint")?.str("videoId").orEmpty()
            val browseId = nav?.obj("browseEndpoint")?.str("browseId").orEmpty()

            when {
                vid.length == 11 && title.isNotBlank() && seenSongs.add(vid) -> {
                    val parts = subtitle.split("·", "•").map { it.trim() }.filter { it.isNotBlank() }
                    val durMs = parts.lastOrNull { DURATION_REGEX.matches(it) }?.let(::parseDurationMs) ?: 0L
                    val artist = parts.firstOrNull {
                        !it.equals("Song", true) && !it.equals("Video", true) && !DURATION_REGEX.matches(it)
                    } ?: "YouTube Music"
                    songs += ExploreTrack(
                        id = "ytm_$vid",
                        source = ExploreSource.YTM,
                        title = title,
                        artist = artist,
                        durationMs = durMs,
                        artworkUrl = art.ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" },
                        youtubeVideoId = vid,
                        sourceUrl = "https://music.youtube.com/watch?v=$vid"
                    )
                }
                browseId.startsWith("MPREb_") && title.isNotBlank() && seenAlbums.add(browseId) -> {
                    albums += ExploreCollection(
                        id = browseId,
                        source = ExploreSource.YTM,
                        type = ExploreDetailType.ALBUM,
                        title = title,
                        subtitle = subtitle,
                        artworkUrl = art,
                        year = YEAR_REGEX.find(subtitle)?.value.orEmpty(),
                        sourceUrl = "https://music.youtube.com/browse/$browseId"
                    )
                }
                (browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RDCLAK")) &&
                    title.isNotBlank() && seenPlaylists.add(browseId) -> {
                    val normId = if (browseId.startsWith("VL")) browseId else "VL$browseId"
                    playlists += ExploreCollection(
                        id = normId,
                        source = ExploreSource.YTM,
                        type = ExploreDetailType.PLAYLIST,
                        title = title,
                        subtitle = subtitle,
                        artworkUrl = art,
                        trackCountLabel = extractTrackCountLabel(subtitle),
                        sourceUrl = "https://music.youtube.com/playlist?list=${normId.removePrefix("VL")}"
                    )
                }
                browseId.startsWith("UC") && title.isNotBlank() && seenArtists.add(browseId) -> {
                    artists += ExploreArtistSummary(
                        id = browseId,
                        source = ExploreSource.YTM,
                        name = title,
                        subtitle = subtitle,
                        artworkUrl = art,
                        sourceUrl = "https://music.youtube.com/channel/$browseId"
                    )
                }
            }
        }

        // 2. Parse all `musicShelfRenderer` sections
        val shelves = mutableListOf<Pair<String, JsonArray>>()
        collectShelves(root, shelves)

        for ((header, items) in shelves) {
            val hLower = header.lowercase(Locale.ROOT)
            for (el in items) {
                val renderer = el.asObj()?.obj("musicResponsiveListItemRenderer") ?: continue
                val browseId = renderer.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId").orEmpty()
                val pageType = renderer.obj("navigationEndpoint")
                    ?.obj("browseEndpoint")
                    ?.obj("browseEndpointContextSupportedConfigs")
                    ?.obj("browseEndpointContextMusicConfig")
                    ?.str("pageType")
                    .orEmpty()

                val isAlbumItem = category == ExploreSearchCategory.ALBUMS ||
                    pageType == "MUSIC_PAGE_TYPE_ALBUM" ||
                    browseId.startsWith("MPREb_") ||
                    hLower.contains("album")
                val isPlaylistItem = category == ExploreSearchCategory.PLAYLISTS ||
                    pageType == "MUSIC_PAGE_TYPE_PLAYLIST" ||
                    browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RDCLAK") ||
                    hLower.contains("playlist")
                val isArtistItem = category == ExploreSearchCategory.ARTISTS ||
                    pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                    browseId.startsWith("UC") ||
                    hLower.contains("artist")

                when {
                    isAlbumItem && browseId.isNotBlank() -> {
                        if (seenAlbums.add(browseId)) {
                            val title = flexColumnText(renderer, 0)
                            val sub = flexColumnText(renderer, 1)
                            val art = extractBestThumbnail(renderer.obj("thumbnail"))
                            if (title.isNotBlank()) {
                                albums += ExploreCollection(
                                    id = browseId,
                                    source = ExploreSource.YTM,
                                    type = ExploreDetailType.ALBUM,
                                    title = title,
                                    subtitle = sub,
                                    artworkUrl = art,
                                    year = YEAR_REGEX.find(sub)?.value.orEmpty(),
                                    sourceUrl = "https://music.youtube.com/browse/$browseId"
                                )
                            }
                        }
                    }
                    isPlaylistItem && browseId.isNotBlank() -> {
                        val normId = if (browseId.startsWith("VL")) browseId else "VL$browseId"
                        if (seenPlaylists.add(normId)) {
                            val title = flexColumnText(renderer, 0)
                            val sub = flexColumnText(renderer, 1)
                            val art = extractBestThumbnail(renderer.obj("thumbnail"))
                            if (title.isNotBlank()) {
                                playlists += ExploreCollection(
                                    id = normId,
                                    source = ExploreSource.YTM,
                                    type = ExploreDetailType.PLAYLIST,
                                    title = title,
                                    subtitle = sub,
                                    artworkUrl = art,
                                    trackCountLabel = extractTrackCountLabel(sub),
                                    sourceUrl = "https://music.youtube.com/playlist?list=${normId.removePrefix("VL")}"
                                )
                            }
                        }
                    }
                    isArtistItem && browseId.isNotBlank() -> {
                        if (seenArtists.add(browseId)) {
                            val name = flexColumnText(renderer, 0)
                            val sub = flexColumnText(renderer, 1)
                            val art = extractBestThumbnail(renderer.obj("thumbnail"))
                            if (name.isNotBlank()) {
                                artists += ExploreArtistSummary(
                                    id = browseId,
                                    source = ExploreSource.YTM,
                                    name = name,
                                    subtitle = sub,
                                    artworkUrl = art,
                                    sourceUrl = "https://music.youtube.com/channel/$browseId"
                                )
                            }
                        }
                    }
                    else -> {
                        parseResponsiveTrack(renderer, defaultAlbum = "")?.let { track ->
                            val vid = track.youtubeVideoId
                            if (!vid.isNullOrBlank() && seenSongs.add(vid)) {
                                // Mark tracks from the dedicated YTM "Songs" section as official audio preference
                                val enriched = if (hLower == "songs" || category == ExploreSearchCategory.SONGS) {
                                    track.copy(isOfficialTopicAudio = true)
                                } else track
                                songs += enriched
                            }
                        }
                    }
                }
            }
        }

        return ExploreSearchResult(
            source = ExploreSource.YTM,
            query = query,
            category = category,
            songs = songs,
            albums = albums,
            playlists = playlists,
            artists = artists
        )
    }

    internal fun parseDetailPageResponse(
        rawJson: String,
        type: ExploreDetailType,
        browseId: String
    ): ExploreDetailPage? {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() ?: return null

        val header = findHeaderMetadata(root)
        val title = header.title.ifBlank { type.label }
        val subtitle = header.subtitle
        val artwork = header.artworkUrl
        val year = header.year.ifBlank { YEAR_REGEX.find(subtitle)?.value.orEmpty() }

        val tracks = mutableListOf<ExploreTrack>()
        val seenVideoIds = hashSetOf<String>()
        val artistAlbums = mutableListOf<ExploreCollection>()
        val artistSingles = mutableListOf<ExploreCollection>()
        val seenCollections = hashSetOf<String>()

        if (type == ExploreDetailType.ARTIST) {
            val shelves = mutableListOf<Pair<String, JsonArray>>()
            collectShelves(root, shelves)
            for ((shelfTitle, items) in shelves) {
                val lower = shelfTitle.lowercase(Locale.ROOT)
                for (el in items) {
                    val obj = el.asObj() ?: continue
                    obj.obj("musicResponsiveListItemRenderer")?.let { renderer ->
                        parseResponsiveTrack(renderer, defaultAlbum = title, defaultArtist = title, defaultArtwork = artwork)
                            ?.let { tr ->
                                val vid = tr.youtubeVideoId
                                if (!vid.isNullOrBlank() && seenVideoIds.add(vid)) {
                                    tracks += tr
                                }
                            }
                    }
                    obj.obj("musicTwoRowItemRenderer")?.let { twoRow ->
                        val colId = twoRow.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId").orEmpty()
                        val colTitle = twoRow.obj("title").runsText()
                        val colSub = twoRow.obj("subtitle").runsText()
                        val colArt = extractBestThumbnail(twoRow.obj("thumbnailRenderer"))
                        if (colId.startsWith("MPREb_") && colTitle.isNotBlank() && seenCollections.add(colId)) {
                            val collection = ExploreCollection(
                                id = colId,
                                source = ExploreSource.YTM,
                                type = ExploreDetailType.ALBUM,
                                title = colTitle,
                                subtitle = colSub.ifBlank { title },
                                artworkUrl = colArt,
                                year = YEAR_REGEX.find(colSub)?.value.orEmpty(),
                                sourceUrl = "https://music.youtube.com/browse/$colId"
                            )
                            if (lower.contains("single") || colSub.contains("Single", ignoreCase = true) || colSub.contains("EP", ignoreCase = true)) {
                                artistSingles += collection
                            } else {
                                artistAlbums += collection
                            }
                        }
                    }
                }
            }
        } else {
            val defaultArtist = if (type == ExploreDetailType.ALBUM) {
                header.primaryArtist.ifBlank {
                    subtitle.split("·", "•").map { it.trim() }
                        .firstOrNull {
                            it.isNotBlank() && !it.equals("Album", true) && !it.equals("Single", true) &&
                                !it.equals("EP", true) && !YEAR_REGEX.matches(it)
                        }.orEmpty()
                }
            } else ""

            collectTracksFromNode(
                node = root,
                defaultAlbum = title,
                defaultArtist = defaultArtist,
                defaultArtwork = artwork,
                defaultYear = year,
                out = tracks,
                seenVideoIds = seenVideoIds
            )
        }

        val canonicalUrl = when (type) {
            ExploreDetailType.PLAYLIST -> "https://music.youtube.com/playlist?list=${browseId.removePrefix("VL")}"
            ExploreDetailType.ALBUM -> "https://music.youtube.com/browse/$browseId"
            ExploreDetailType.ARTIST -> "https://music.youtube.com/channel/$browseId"
        }

        return ExploreDetailPage(
            source = ExploreSource.YTM,
            type = type,
            id = browseId,
            title = title,
            subtitle = subtitle,
            artworkUrl = artwork.ifBlank { tracks.firstOrNull()?.artworkUrl.orEmpty() },
            year = year,
            sourceUrl = canonicalUrl,
            tracks = tracks,
            albums = artistAlbums,
            singles = artistSingles
        )
    }

    private data class ParsedHeader(
        val title: String = "",
        val subtitle: String = "",
        val primaryArtist: String = "",
        val artworkUrl: String = "",
        val year: String = ""
    )

    private fun findHeaderMetadata(root: JsonElement): ParsedHeader {
        var found: ParsedHeader? = null
        fun walk(el: JsonElement?) {
            if (el == null || found != null) return
            when (el) {
                is JsonObject -> {
                    el.obj("musicResponsiveHeaderRenderer")?.let { h ->
                        val title = h.obj("title").runsText()
                        val sub = h.obj("subtitle").runsText()
                        val secondSub = h.obj("secondSubtitle").runsText()
                        val strapline = h.obj("straplineTextOne").runsText()
                        val art = extractBestThumbnail(h.obj("thumbnail"))
                        val combinedSub = listOf(strapline, sub, secondSub)
                            .filter { it.isNotBlank() }
                            .distinct()
                            .joinToString(" · ")
                        found = ParsedHeader(
                            title = title,
                            subtitle = combinedSub,
                            primaryArtist = strapline,
                            artworkUrl = art,
                            year = YEAR_REGEX.find(sub)?.value.orEmpty()
                        )
                        return
                    }
                    el.obj("musicDetailHeaderRenderer")?.let { h ->
                        val title = h.obj("title").runsText()
                        val sub = h.obj("subtitle").runsText()
                        val secondSub = h.obj("secondSubtitle").runsText()
                        val art = extractBestThumbnail(h.obj("thumbnail"))
                        found = ParsedHeader(
                            title = title,
                            subtitle = listOf(sub, secondSub).filter { it.isNotBlank() }.joinToString(" · "),
                            artworkUrl = art,
                            year = YEAR_REGEX.find(sub)?.value.orEmpty()
                        )
                        return
                    }
                    el.obj("musicImmersiveHeaderRenderer")?.let { h ->
                        val title = h.obj("title").runsText()
                        val desc = h.obj("description").runsText()
                        val subs = h.obj("subscriptionButton")?.obj("subscribeButtonRenderer")
                            ?.obj("subscriberCountText").runsText()
                        val art = extractBestThumbnail(h.obj("thumbnail"))
                        found = ParsedHeader(
                            title = title,
                            subtitle = subs.ifBlank { desc.take(100) },
                            primaryArtist = title,
                            artworkUrl = art
                        )
                        return
                    }
                    el.obj("musicVisualHeaderRenderer")?.let { h ->
                        val title = h.obj("title").runsText()
                        val art = extractBestThumbnail(h.obj("foregroundThumbnail"))
                            .ifBlank { extractBestThumbnail(h.obj("thumbnail")) }
                        found = ParsedHeader(
                            title = title,
                            subtitle = "Artist",
                            primaryArtist = title,
                            artworkUrl = art
                        )
                        return
                    }
                    for ((_, v) in el) walk(v)
                }
                is JsonArray -> el.forEach { walk(it) }
                else -> Unit
            }
        }
        walk(root)
        return found ?: ParsedHeader()
    }

    private fun collectTracksFromNode(
        node: JsonElement?,
        defaultAlbum: String,
        defaultArtist: String = "",
        defaultArtwork: String = "",
        defaultYear: String = "",
        out: MutableList<ExploreTrack>,
        seenVideoIds: MutableSet<String>
    ) {
        if (node == null) return
        when (node) {
            is JsonObject -> {
                node.obj("musicResponsiveListItemRenderer")?.let { renderer ->
                    parseResponsiveTrack(
                        renderer = renderer,
                        defaultAlbum = defaultAlbum,
                        defaultArtist = defaultArtist,
                        defaultArtwork = defaultArtwork,
                        defaultYear = defaultYear
                    )?.let { tr ->
                        val vid = tr.youtubeVideoId
                        if (!vid.isNullOrBlank() && seenVideoIds.add(vid)) {
                            out += tr
                        }
                    }
                }
                for ((_, v) in node) {
                    collectTracksFromNode(v, defaultAlbum, defaultArtist, defaultArtwork, defaultYear, out, seenVideoIds)
                }
            }
            is JsonArray -> node.forEach {
                collectTracksFromNode(it, defaultAlbum, defaultArtist, defaultArtwork, defaultYear, out, seenVideoIds)
            }
            else -> Unit
        }
    }

    private fun parseResponsiveTrack(
        renderer: JsonObject,
        defaultAlbum: String = "",
        defaultArtist: String = "",
        defaultArtwork: String = "",
        defaultYear: String = ""
    ): ExploreTrack? {
        val videoId = extractVideoId(renderer) ?: return null
        val title = flexColumnText(renderer, 0)
        if (title.isBlank() || title.equals("[Deleted video]", true) || title.equals("[Private video]", true)) {
            return null
        }

        val col1Runs = flexColumnRuns(renderer, 1)
        val col2Runs = flexColumnRuns(renderer, 2)
        val fixedRuns = renderer.arr("fixedColumns")
            ?.firstOrNull()?.asObj()
            ?.obj("musicResponsiveListItemFixedColumnRenderer")
            ?.obj("text")?.arr("runs").orEmpty()

        var artistParts = mutableListOf<String>()
        var album = ""
        var durationMs = 0L
        var isTopicOrOfficial = false

        val allMetaRuns = col1Runs + col2Runs + fixedRuns
        for (runEl in allMetaRuns) {
            val run = runEl.asObj() ?: continue
            val text = run.str("text").trim()
            if (text.isEmpty() || text == "•" || text == "·" || text == "&" || text == ",") continue
            if (text.equals("Song", true) || text.equals("Video", true)) continue
            if (text.contains("plays", true) || text.contains("views", true)) continue

            if (DURATION_REGEX.matches(text)) {
                if (durationMs == 0L) durationMs = parseDurationMs(text)
                continue
            }

            val browseId = run.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId").orEmpty()
            val pageType = run.obj("navigationEndpoint")?.obj("browseEndpoint")
                ?.obj("browseEndpointContextSupportedConfigs")
                ?.obj("browseEndpointContextMusicConfig")
                ?.str("pageType").orEmpty()

            when {
                pageType == "MUSIC_PAGE_TYPE_ALBUM" || browseId.startsWith("MPREb_") -> {
                    if (album.isBlank()) album = text
                }
                pageType == "MUSIC_PAGE_TYPE_ARTIST" || browseId.startsWith("UC") -> {
                    if (text.endsWith("- Topic", ignoreCase = true)) isTopicOrOfficial = true
                    artistParts += text.removeSuffix(" - Topic").trim()
                }
                else -> {
                    if (artistParts.isEmpty() && !YEAR_REGEX.matches(text)) {
                        if (text.endsWith("- Topic", ignoreCase = true)) isTopicOrOfficial = true
                        artistParts += text.removeSuffix(" - Topic").trim()
                    }
                }
            }
        }

        // Check videoType == MUSIC_VIDEO_TYPE_ATV (official audio-only track on YTM!)
        val videoType = renderer.obj("overlay")
            ?.obj("musicItemThumbnailOverlayRenderer")
            ?.obj("content")
            ?.obj("musicPlayButtonRenderer")
            ?.obj("playNavigationEndpoint")
            ?.obj("watchEndpoint")
            ?.obj("watchEndpointMusicSupportedConfigs")
            ?.obj("watchEndpointMusicConfig")
            ?.str("musicVideoType").orEmpty()
        if (videoType == "MUSIC_VIDEO_TYPE_ATV") {
            isTopicOrOfficial = true
        }

        val artist = artistParts.distinct().joinToString(", ").ifBlank { defaultArtist.ifBlank { "YouTube Music" } }
        val rank = renderer.obj("customIndexColumn")
            ?.obj("musicCustomIndexColumnRenderer")
            ?.obj("text").runsText().trim().toIntOrNull()
        val art = extractBestThumbnail(renderer.obj("thumbnail"))
            .ifBlank { defaultArtwork }
            .ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }
        val explicit = renderer.arr("badges")?.any { b ->
            b.asObj()?.obj("musicInlineBadgeRenderer")?.obj("icon")?.str("iconType") == "MUSIC_EXPLICIT_BADGE"
        } == true

        return ExploreTrack(
            id = "ytm_$videoId",
            source = ExploreSource.YTM,
            title = title,
            artist = artist,
            album = album.ifBlank { defaultAlbum },
            durationMs = durationMs,
            artworkUrl = art,
            year = defaultYear,
            rank = rank,
            youtubeVideoId = videoId,
            explicit = explicit,
            sourceUrl = "https://music.youtube.com/watch?v=$videoId",
            isOfficialTopicAudio = isTopicOrOfficial
        )
    }

    private fun extractVideoId(renderer: JsonObject): String? {
        renderer.obj("playlistItemData")?.str("videoId")?.takeIf { it.length == 11 }?.let { return it }
        renderer.obj("overlay")
            ?.obj("musicItemThumbnailOverlayRenderer")
            ?.obj("content")
            ?.obj("musicPlayButtonRenderer")
            ?.obj("playNavigationEndpoint")
            ?.obj("watchEndpoint")
            ?.str("videoId")
            ?.takeIf { it.length == 11 }
            ?.let { return it }
        flexColumnRuns(renderer, 0).firstNotNullOfOrNull { runEl ->
            runEl.asObj()?.obj("navigationEndpoint")?.obj("watchEndpoint")?.str("videoId")
                ?.takeIf { it.length == 11 }
        }?.let { return it }
        return null
    }

    private fun collectShelves(node: JsonElement?, out: MutableList<Pair<String, JsonArray>>) {
        if (node == null) return
        when (node) {
            is JsonObject -> {
                node.obj("musicCarouselShelfRenderer")?.let { shelf ->
                    val title = shelf.obj("header")?.obj("musicCarouselShelfBasicHeaderRenderer")
                        ?.obj("title").runsText()
                    shelf.arr("contents")?.let { arr -> out += title to arr }
                }
                node.obj("musicShelfRenderer")?.let { shelf ->
                    val title = shelf.obj("title").runsText()
                    shelf.arr("contents")?.let { arr -> out += title to arr }
                }
                node.obj("musicPlaylistShelfRenderer")?.let { shelf ->
                    shelf.arr("contents")?.let { arr -> out += "Playlist" to arr }
                }
                for ((_, v) in node) collectShelves(v, out)
            }
            is JsonArray -> node.forEach { collectShelves(it, out) }
            else -> Unit
        }
    }

    private fun collectCardShelves(node: JsonElement?): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        fun walk(el: JsonElement?) {
            if (el == null) return
            when (el) {
                is JsonObject -> {
                    el.obj("musicCardShelfRenderer")?.let { out += it }
                    for ((_, v) in el) walk(v)
                }
                is JsonArray -> el.forEach { walk(it) }
                else -> Unit
            }
        }
        walk(node)
        return out
    }

    private fun findArtistTopSongsBrowseId(node: JsonElement?): String? {
        if (node == null) return null
        when (node) {
            is JsonObject -> {
                node.obj("musicShelfRenderer")?.let { shelf ->
                    val title = shelf.obj("title").runsText().lowercase(Locale.ROOT)
                    if (title.contains("song")) {
                        val id = shelf.obj("bottomEndpoint")?.obj("browseEndpoint")?.str("browseId")
                        if (!id.isNullOrBlank()) return id
                    }
                }
                for ((_, v) in node) {
                    findArtistTopSongsBrowseId(v)?.let { return it }
                }
            }
            is JsonArray -> node.forEach {
                findArtistTopSongsBrowseId(it)?.let { found -> return found }
            }
            else -> Unit
        }
        return null
    }

    private fun findContinuationToken(node: JsonElement?): String? {
        if (node == null) return null
        when (node) {
            is JsonObject -> {
                node.obj("continuationItemRenderer")
                    ?.obj("continuationEndpoint")
                    ?.obj("continuationCommand")
                    ?.str("token")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { return it }
                node.obj("nextContinuationData")
                    ?.str("continuation")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { return it }
                for ((_, v) in node) {
                    findContinuationToken(v)?.let { return it }
                }
            }
            is JsonArray -> node.forEach {
                findContinuationToken(it)?.let { token -> return token }
            }
            else -> Unit
        }
        return null
    }

    private fun flexColumnRuns(renderer: JsonObject, colIndex: Int): List<JsonElement> =
        renderer.arr("flexColumns")
            ?.getOrNull(colIndex)?.asObj()
            ?.obj("musicResponsiveListItemFlexColumnRenderer")
            ?.obj("text")?.arr("runs")
            ?.toList()
            .orEmpty()

    private fun flexColumnText(renderer: JsonObject, colIndex: Int): String =
        flexColumnRuns(renderer, colIndex)
            .mapNotNull { it.asObj()?.str("text") }
            .joinToString("")
            .trim()

    private fun extractBestThumbnail(container: JsonObject?): String {
        if (container == null) return ""
        val thumbs = container.obj("musicThumbnailRenderer")?.obj("thumbnail")?.arr("thumbnails")
            ?: container.obj("croppedSquareThumbnailRenderer")?.obj("thumbnail")?.arr("thumbnails")
            ?: container.obj("thumbnail")?.arr("thumbnails")
            ?: container.arr("thumbnails")
            ?: return ""
        val rawUrl = thumbs.lastOrNull()?.asObj()?.str("url").orEmpty()
        if (rawUrl.isBlank()) return ""
        return if (rawUrl.contains("lh3.googleusercontent.com") && IMAGE_SIZE_REGEX.containsMatchIn(rawUrl)) {
            rawUrl.replace(IMAGE_SIZE_REGEX, "=w544-h544-l90-rj")
        } else {
            rawUrl
        }
    }

    private fun extractTrackCountLabel(subtitle: String): String {
        val m = Regex("(\\d+[\\d,]*\\s+(?:songs|tracks))", RegexOption.IGNORE_CASE).find(subtitle)
        return m?.groupValues?.getOrNull(1).orEmpty()
    }

    private fun parseDurationMs(text: String): Long {
        val parts = text.trim().split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60L + parts[1]) * 1000L
            3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1000L
            else -> 0L
        }
    }
}

// Shared lightweight JsonElement navigation extensions for Explore parsers
internal fun JsonElement?.asObj(): JsonObject? = this as? JsonObject
internal fun JsonObject?.obj(key: String): JsonObject? = this?.get(key) as? JsonObject
internal fun JsonObject?.arr(key: String): JsonArray? = this?.get(key) as? JsonArray
internal fun JsonObject?.str(key: String): String =
    (this?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject?.long(key: String): Long =
    (this?.get(key) as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L
internal fun JsonObject?.runsText(): String =
    this?.arr("runs")?.mapNotNull { it.asObj()?.str("text") }?.joinToString("")?.trim()
        ?: this?.str("simpleText").orEmpty()
