package com.mizz.player.library.repository

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.mizz.player.library.db.MusicFolderDao
import com.mizz.player.library.db.MusicFolderEntity
import com.mizz.player.library.db.PlaylistDao
import com.mizz.player.library.db.PlaylistEntity
import com.mizz.player.library.db.PlaylistTrackCrossRef
import com.mizz.player.library.db.PlaylistTrackDao
import com.mizz.player.library.db.TrackDao
import com.mizz.player.library.db.TrackEntity
import com.mizz.player.library.metadata.AudioMetadataExtractor
import com.mizz.player.library.model.AudioTrack
import com.mizz.player.library.model.FolderNode
import com.mizz.player.library.model.LibraryViewMode
import com.mizz.player.library.model.Playlist
import com.mizz.player.library.model.TrackSourceType
import com.mizz.player.library.model.TrackTagEditRequest
import com.mizz.player.library.storage.PlaylistCoverStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LibraryRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val trackDao: TrackDao,
    private val playlistDao: PlaylistDao,
    private val playlistTrackDao: PlaylistTrackDao,
    private val musicFolderDao: MusicFolderDao,
    private val playlistCoverStore: PlaylistCoverStore
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _viewMode = MutableStateFlow(LibraryViewMode.LIST)
    val viewMode: StateFlow<LibraryViewMode> = _viewMode.asStateFlow()

    val tracks: Flow<List<AudioTrack>> = trackDao.observeAll().map { entities ->
        // Deduplicate defensively by canonical file path so two ID schemes (ms_ vs fs_) can never show duplicates
        val seenByPath = linkedMapOf<String, TrackEntity>()
        val result = mutableListOf<TrackEntity>()
        for (entity in entities) {
            val pathKey = canonicalPathKey(entity.path)
            if (pathKey.isEmpty()) {
                result.add(entity)
                continue
            }
            val prev = seenByPath[pathKey]
            if (prev == null) {
                seenByPath[pathKey] = entity
                result.add(entity)
            } else {
                // Prefer the row with youtubeVideoId or canonical ms_ MediaStore ID
                val replacePrev = (entity.youtubeVideoId != null && prev.youtubeVideoId == null) ||
                    (entity.id.startsWith("ms_") && !prev.id.startsWith("ms_"))
                if (replacePrev) {
                    val merged = if (entity.youtubeVideoId == null && prev.youtubeVideoId != null) {
                        entity.copy(youtubeVideoId = prev.youtubeVideoId)
                    } else entity
                    seenByPath[pathKey] = merged
                    val idx = result.indexOfFirst { it.id == prev.id }
                    if (idx >= 0) result[idx] = merged
                }
            }
        }
        result.map { it.toDomain() }
    }

    val playlists: Flow<List<Playlist>> = combine(
        playlistDao.observeAll(),
        playlistTrackDao.observeAll()
    ) { entities, allRefs ->
        val refsByPlaylist = allRefs.groupBy { it.playlistId }
        entities.map { entity ->
            val orderedIds = refsByPlaylist[entity.id]
                ?.sortedBy { it.position }
                ?.map { it.trackId }
                .orEmpty()
            entity.toDomain(json, orderedIds)
        }
    }

    val musicFolders: Flow<List<MusicFolderEntity>> = musicFolderDao.observeAll()

    val folderNodes: Flow<List<FolderNode>> = tracks.map { list ->
        list.groupBy { it.folderPath.ifBlank { "/Music" } }
            .entries
            .sortedBy { it.key.lowercase(Locale.ROOT) }
            .map { (folderPath, items) ->
                FolderNode(
                    path = folderPath,
                    displayName = folderPath.substringAfterLast('/').ifBlank { folderPath },
                    trackCount = items.size
                )
            }
    }

    fun setViewMode(mode: LibraryViewMode) {
        _viewMode.value = mode
    }

    suspend fun addSafFolder(treeUri: String, displayName: String) {
        musicFolderDao.upsert(
            MusicFolderEntity(
                treeUri = treeUri,
                displayName = displayName.ifBlank { treeUri },
                addedAtMs = System.currentTimeMillis()
            )
        )
    }

    suspend fun removeSafFolder(treeUri: String) {
        musicFolderDao.deleteByUri(treeUri)
    }

    private fun canonicalPathKey(rawPath: String): String {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) return ""
        val normalized = if (trimmed.startsWith("/sdcard/")) {
            "/storage/emulated/0/" + trimmed.removePrefix("/sdcard/")
        } else {
            trimmed
        }
        return try {
            val f = File(normalized)
            (if (f.exists()) f.canonicalPath else normalized).lowercase(Locale.ROOT)
        } catch (_: Exception) {
            normalized.lowercase(Locale.ROOT)
        }
    }

    suspend fun upsertLocalDownloadedTrack(track: AudioTrack) = withContext(Dispatchers.IO) {
        val entity = track.toEntity()
        val targetPathKey = canonicalPathKey(entity.path)
        val existing = runCatching { trackDao.observeAll().first() }.getOrDefault(emptyList())
        val duplicateIds = mutableListOf<String>()
        for (old in existing) {
            if (old.id == entity.id) continue
            val samePath = targetPathKey.isNotEmpty() && canonicalPathKey(old.path) == targetPathKey
            val sameUri = entity.contentUri.isNotBlank() && old.contentUri == entity.contentUri
            if (samePath || sameUri) {
                playlistTrackDao.remapTrackId(old.id, entity.id)
                duplicateIds.add(old.id)
            }
        }
        trackDao.upsertAll(listOf(entity))
        if (duplicateIds.isNotEmpty()) {
            duplicateIds.chunked(200).forEach { trackDao.deleteByIds(it) }
        }
    }

    suspend fun scanDeviceLibrary() = withContext(Dispatchers.IO) {
        if (_isScanning.value) return@withContext
        _isScanning.value = true
        try {
            val found = linkedMapOf<String, TrackEntity>()
            val supportedExts = setOf(
                "flac", "wav", "alac", "aiff", "aif", "wv", "ape",
                "dsf", "dff", "mp3", "aac", "m4a", "opus", "ogg", "webm"
            )

            // 1. Android MediaStore FIRST so all standard public files (including Music/Mizz/Downloads)
            //    use canonical `ms_<id>` primary keys — matching TrackDownloadManager 1-to-1!
            scanMediaStore(found, supportedExts)

            // 2. App-owned permanent offline downloads
            val offlineDir = File(context.filesDir, "offline_music")
            if (offlineDir.exists() && offlineDir.isDirectory) {
                walkFileDir(offlineDir, 0, supportedExts, found, isOfflineDownloads = true)
            }

            // 3. Persisted SAF DocumentTree folders
            val safFolders = runCatching { musicFolderDao.observeAll().first() }.getOrDefault(emptyList())
            for (folder in safFolders) {
                val treeUri = runCatching { Uri.parse(folder.treeUri) }.getOrNull() ?: continue
                val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: continue
                walkSafTree(rootDoc, folder.displayName, 0, supportedExts, found)
            }

            // 4. Standard Android public directories (supplements files MediaStore hasn't indexed yet, e.g. DSD)
            val extRoot = Environment.getExternalStorageDirectory()
            if (extRoot != null && extRoot.exists()) {
                val standardDirs = listOf("Music", "Download", "Downloads", "Audio", "Podcasts", "Recordings")
                for (sub in standardDirs) {
                    val dir = File(extRoot, sub)
                    if (dir.exists() && dir.isDirectory) {
                        walkFileDir(dir, 0, supportedExts, found, isOfflineDownloads = false)
                    }
                }
            }

            val existing = runCatching { trackDao.observeAll().first() }.getOrDefault(emptyList())
            if (found.isNotEmpty()) {
                // Preserve youtubeVideoId AND user-edited tags/covers (`hasCustomTags`) across rescans & ID migrations
                val existingById = existing.associateBy { it.id }
                val existingByPath = existing.filter { it.path.isNotBlank() }
                    .associateBy { canonicalPathKey(it.path) }

                val merged = found.values.map { entity ->
                    val pathKey = canonicalPathKey(entity.path)
                    val prev = existingById[entity.id] ?: existingByPath[pathKey]
                    val preservedYt = entity.youtubeVideoId ?: prev?.youtubeVideoId
                    val effectiveDate = if (entity.dateAddedMs > 0L) entity.dateAddedMs else (prev?.dateAddedMs ?: 0L)
                    var outEntity = entity.copy(
                        youtubeVideoId = preservedYt,
                        dateAddedMs = effectiveDate
                    )
                    if (prev != null && prev.hasCustomTags) {
                        outEntity = outEntity.copy(
                            title = prev.title,
                            artist = prev.artist,
                            albumArtist = prev.albumArtist,
                            composer = prev.composer,
                            album = prev.album,
                            genre = prev.genre,
                            year = prev.year,
                            artworkUri = prev.artworkUri.ifBlank { outEntity.artworkUri },
                            hasCustomTags = true
                        )
                    }
                    outEntity
                }

                val mergedIds = merged.map { it.id }.toSet()
                val mergedByPath = merged.mapNotNull { e ->
                    val k = canonicalPathKey(e.path)
                    if (k.isNotEmpty()) k to e.id else null
                }.toMap()
                val mergedByUri = merged.mapNotNull { e ->
                    if (e.contentUri.isNotBlank()) e.contentUri to e.id else null
                }.toMap()

                // Remove duplicate-path rows (e.g. old fs_ duplicate alongside canonical ms_ row) and deleted-file ghosts
                val staleIds = mutableListOf<String>()
                for (old in existing) {
                    if (old.id in mergedIds) continue
                    val oldPathKey = canonicalPathKey(old.path)
                    val replacementId = mergedByPath[oldPathKey] ?: mergedByUri[old.contentUri]
                    if (replacementId != null && replacementId != old.id) {
                        playlistTrackDao.remapTrackId(old.id, replacementId)
                        staleIds.add(old.id)
                    } else if (old.sourceType == TrackSourceType.LOCAL_FILE.name) {
                        // Prune local rows whose underlying file was deleted from storage
                        val fileStillExists = old.path.isNotBlank() && runCatching { File(old.path).exists() }.getOrDefault(false)
                        if (!fileStillExists) {
                            staleIds.add(old.id)
                        }
                    }
                }

                trackDao.upsertAll(merged)
                if (staleIds.isNotEmpty()) {
                    staleIds.chunked(200).forEach { trackDao.deleteByIds(it) }
                }
            }
        } finally {
            _isScanning.value = false
        }
    }

    private fun walkSafTree(
        dir: DocumentFile,
        virtualPath: String,
        depth: Int,
        exts: Set<String>,
        out: MutableMap<String, TrackEntity>
    ) {
        if (depth > 8 || !dir.isDirectory) return
        val children = dir.listFiles()
        val folderCoverUri = children.firstOrNull { child ->
            child.isFile && child.name?.lowercase(Locale.ROOT) in setOf(
                "cover.jpg", "cover.png", "folder.jpg", "folder.png", "front.jpg", "album.jpg"
            )
        }?.uri?.toString()

        for (child in children) {
            val name = child.name ?: continue
            if (name.startsWith(".")) continue
            if (child.isDirectory) {
                walkSafTree(child, "$virtualPath/$name", depth + 1, exts, out)
            } else if (child.isFile && child.length() > 16 * 1024) {
                val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (ext !in exts) continue
                val uriStr = child.uri.toString()
                val key = "saf_${uriStr.lowercase(Locale.ROOT)}"
                if (out.containsKey(key)) continue

                val trackId = "saf_${uriStr.hashCode().toUInt()}"
                val meta = AudioMetadataExtractor.extract(
                    context = context,
                    trackId = trackId,
                    filePath = null,
                    contentUriStr = uriStr,
                    fallbackFileName = name,
                    fallbackFolderName = virtualPath.substringAfterLast('/'),
                    externalFolderArtUri = folderCoverUri
                )

                out[key] = TrackEntity(
                    id = trackId,
                    title = meta.title,
                    artist = meta.artist,
                    albumArtist = meta.albumArtist,
                    album = meta.album,
                    genre = meta.genre,
                    composer = meta.composer,
                    year = meta.year,
                    discNumber = meta.discNumber,
                    trackNumber = meta.trackNumber,
                    path = "$virtualPath/$name",
                    folderPath = virtualPath,
                    contentUri = uriStr,
                    artworkUri = meta.artworkUri,
                    codec = meta.codec,
                    sampleRateHz = meta.sampleRateHz,
                    bitDepth = meta.bitDepth,
                    bitrateKbps = meta.bitrateKbps,
                    durationMs = meta.durationMs,
                    sizeBytes = child.length(),
                    cueStartMs = 0L,
                    cueEndMs = 0L,
                    sourceType = TrackSourceType.SAF_DOCUMENT.name,
                    youtubeVideoId = null,
                    isSavedLocally = true,
                    dateAddedMs = child.lastModified().coerceAtLeast(0L)
                )
            }
        }
    }

    private fun walkFileDir(
        dir: File,
        depth: Int,
        exts: Set<String>,
        out: MutableMap<String, TrackEntity>,
        isOfflineDownloads: Boolean
    ) {
        if (depth > 6 || !dir.exists() || !dir.canRead()) return
        val name = dir.name
        if (name.startsWith(".") || name.equals("Android", ignoreCase = true)) return
        val files = dir.listFiles() ?: return
        val externalArt = findExternalFolderArt(dir)
        val offlineCoversDir = File(context.filesDir, "offline_covers")

        for (file in files) {
            if (file.isDirectory) {
                walkFileDir(file, depth + 1, exts, out, isOfflineDownloads)
            } else if (file.isFile && !file.name.endsWith(".json") && file.length() > 16 * 1024) {
                val ext = file.extension.lowercase(Locale.ROOT)
                if (ext !in exts) continue
                val absPath = file.absolutePath
                val key = canonicalPathKey(absPath)
                if (out.containsKey(key)) continue

                val trackId = "fs_${absPath.hashCode().toUInt()}"
                val companionArt = if (isOfflineDownloads) {
                    val savedCover = File(offlineCoversDir, "$trackId.jpg")
                    if (savedCover.exists() && savedCover.length() > 128) Uri.fromFile(savedCover).toString() else externalArt
                } else externalArt

                val meta = AudioMetadataExtractor.extract(
                    context = context,
                    trackId = trackId,
                    filePath = absPath,
                    contentUriStr = Uri.fromFile(file).toString(),
                    fallbackFileName = file.name,
                    fallbackFolderName = if (isOfflineDownloads) "Mizz Downloads" else (file.parentFile?.name ?: "Local Folder"),
                    externalFolderArtUri = companionArt
                )

                out[key] = TrackEntity(
                    id = trackId,
                    title = meta.title,
                    artist = meta.artist,
                    albumArtist = meta.albumArtist,
                    album = meta.album,
                    genre = meta.genre,
                    composer = meta.composer,
                    year = meta.year,
                    discNumber = meta.discNumber,
                    trackNumber = meta.trackNumber,
                    path = absPath,
                    folderPath = if (isOfflineDownloads) "/Mizz Downloads" else (file.parent ?: "/Music"),
                    contentUri = Uri.fromFile(file).toString(),
                    artworkUri = meta.artworkUri,
                    codec = meta.codec,
                    sampleRateHz = meta.sampleRateHz,
                    bitDepth = meta.bitDepth,
                    bitrateKbps = meta.bitrateKbps,
                    durationMs = meta.durationMs,
                    sizeBytes = file.length(),
                    cueStartMs = 0L,
                    cueEndMs = 0L,
                    sourceType = TrackSourceType.LOCAL_FILE.name,
                    youtubeVideoId = null,
                    isSavedLocally = true,
                    dateAddedMs = file.lastModified().coerceAtLeast(0L)
                )
            }
        }
    }

    private fun scanMediaStore(out: MutableMap<String, TrackEntity>, supportedExts: Set<String>) {
        try {
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.RELATIVE_PATH,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.DATE_MODIFIED
            )
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Audio.Media.SIZE} > 16384",
                null,
                "${MediaStore.Audio.Media.TITLE} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val msTitle = cursor.getString(1)
                    val msArtist = cursor.getString(2)
                    val msAlbum = cursor.getString(3)
                    val msDuration = cursor.getLong(4)
                    val dataPath = cursor.getString(5) ?: ""
                    val displayName = cursor.getString(6) ?: msTitle ?: "track.mp3"
                    val size = cursor.getLong(7)
                    val relPath = cursor.getString(8)?.trimEnd('/') ?: ""
                    val dateAddedSec = cursor.getLong(9)
                    val dateModifiedSec = cursor.getLong(10)
                    val effectiveDateMs = maxOf(dateAddedSec, dateModifiedSec) * 1000L

                    val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    if (ext.isNotEmpty() && ext !in supportedExts) continue

                    val effectivePath = when {
                        dataPath.isNotBlank() -> dataPath
                        relPath.isNotBlank() -> "/storage/emulated/0/$relPath/$displayName"
                        else -> "/Music/$displayName"
                    }
                    val key = canonicalPathKey(effectivePath)
                    if (key.isNotEmpty() && out.containsKey(key)) continue

                    val trackId = "ms_$id"
                    val contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id).toString()
                    val folderPath = when {
                        dataPath.contains('/') -> dataPath.substringBeforeLast('/')
                        relPath.isNotBlank() -> "/storage/emulated/0/$relPath"
                        else -> "/Music"
                    }
                    val folderName = folderPath.substringAfterLast('/').ifBlank { "Music" }
                    val externalArt = dataPath.takeIf { it.isNotBlank() }?.let { findExternalFolderArt(File(it).parentFile) }

                    val meta = AudioMetadataExtractor.extract(
                        context = context,
                        trackId = trackId,
                        filePath = dataPath.takeIf { it.isNotBlank() },
                        contentUriStr = contentUri,
                        fallbackFileName = displayName,
                        fallbackFolderName = folderName,
                        existingTitle = msTitle,
                        existingArtist = msArtist,
                        existingAlbum = msAlbum,
                        existingDurationMs = msDuration,
                        externalFolderArtUri = externalArt
                    )

                    val mapKey = key.ifEmpty { trackId }
                    out[mapKey] = TrackEntity(
                        id = trackId,
                        title = meta.title,
                        artist = meta.artist,
                        albumArtist = meta.albumArtist,
                        album = meta.album,
                        genre = meta.genre,
                        composer = meta.composer,
                        year = meta.year,
                        discNumber = meta.discNumber,
                        trackNumber = meta.trackNumber,
                        path = dataPath.ifBlank { "$folderPath/$displayName" },
                        folderPath = folderPath,
                        contentUri = contentUri,
                        artworkUri = meta.artworkUri,
                        codec = meta.codec,
                        sampleRateHz = meta.sampleRateHz,
                        bitDepth = meta.bitDepth,
                        bitrateKbps = meta.bitrateKbps,
                        durationMs = meta.durationMs,
                        sizeBytes = size,
                        cueStartMs = 0L,
                        cueEndMs = 0L,
                        sourceType = TrackSourceType.LOCAL_FILE.name,
                        youtubeVideoId = null,
                        isSavedLocally = true,
                        dateAddedMs = if (effectiveDateMs > 0L) effectiveDateMs else {
                            dataPath.takeIf { it.isNotBlank() }?.let { runCatching { File(it).lastModified() }.getOrDefault(0L) } ?: 0L
                        }
                    )
                }
            }
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }
    }

    private fun findExternalFolderArt(folder: File?): String? {
        if (folder == null || !folder.isDirectory || !folder.canRead()) return null
        val candidates = listOf("cover.jpg", "cover.png", "folder.jpg", "folder.png", "front.jpg", "album.jpg")
        for (name in candidates) {
            val f = File(folder, name)
            if (f.exists() && f.isFile) return Uri.fromFile(f).toString()
        }
        return null
    }

    /**
     * Creates a pure database-backed virtual playlist. Never creates storage folders or modifies user files.
     */
    suspend fun createPlaylist(name: String): Playlist = withContext(Dispatchers.IO) {
        val cleanName = name.trim().ifBlank { "Untitled Playlist" }
        val playlist = Playlist(
            id = "pl_${System.currentTimeMillis()}",
            name = cleanName
        )
        playlistDao.upsert(playlist.toEntity(json))
        playlist
    }

    suspend fun saveYouTubeReferencePlaylist(
        name: String,
        listId: String?,
        sourceUrl: String?,
        tracks: List<AudioTrack>
    ): Playlist = withContext(Dispatchers.IO) {
        val cleanName = name.trim().ifBlank { "YouTube Playlist" }
        val playlist = Playlist(
            id = "ytref_${System.currentTimeMillis()}",
            name = cleanName,
            isYouTubeReference = true,
            youtubeListId = listId,
            sourceUrl = sourceUrl,
            artworkUri = tracks.firstOrNull()?.artworkUri.orEmpty(),
            youtubeTracks = tracks
        )
        playlistDao.upsert(playlist.toEntity(json))
        playlist
    }

    suspend fun upsertPlaylist(playlist: Playlist) = withContext(Dispatchers.IO) {
        playlistDao.upsert(playlist.toEntity(json))
    }

    /**
     * Re-syncs a saved YouTube Reference playlist against freshly fetched live YouTube tracks.
     * Strictly updates ONLY the playlist reference record in Room — never modifies or deletes
     * any locally saved audio files or Library track rows.
     */
    suspend fun syncYouTubeReferencePlaylist(
        existing: Playlist,
        freshYouTubeTracks: List<AudioTrack>,
        allLocalTracks: List<AudioTrack>
    ): com.mizz.player.library.model.YouTubePlaylistSyncSummary = withContext(Dispatchers.IO) {
        val summary = com.mizz.player.library.model.computeYouTubePlaylistSync(
            existing = existing,
            freshYouTubeTracks = freshYouTubeTracks,
            allLocalTracks = allLocalTracks
        )
        playlistDao.upsert(summary.updatedPlaylist.toEntity(json))
        summary
    }

    /**
     * Renames a virtual playlist in Room only — never touches files or folders on storage.
     */
    suspend fun renamePlaylist(playlist: Playlist, newName: String): Playlist = withContext(Dispatchers.IO) {
        val clean = newName.trim().ifBlank { return@withContext playlist }
        playlistDao.rename(playlist.id, clean, System.currentTimeMillis())
        playlist.copy(name = clean)
    }

    /**
     * Deletes ONLY the database playlist record (cascading `playlist_tracks`) and its app-private cover thumbnail.
     * User audio files on device storage are NEVER modified or deleted.
     */
    suspend fun deletePlaylist(playlist: Playlist) = withContext(Dispatchers.IO) {
        playlistCoverStore.removeCustomCover(playlist.id)
        playlistDao.deleteById(playlist.id)
    }

    /**
     * Adds a track reference into `playlist_tracks` purely in Room.
     * The same track can belong to multiple playlists simultaneously without moving or duplicating files.
     */
    suspend fun addTrackToPlaylist(playlist: Playlist, trackId: String): Boolean = withContext(Dispatchers.IO) {
        if (playlist.isYouTubeReference) return@withContext false
        val existing = playlistTrackDao.getForPlaylist(playlist.id)
        if (existing.any { it.trackId == trackId }) return@withContext true

        val entity = trackDao.getById(trackId)
        val nextPos = (playlistTrackDao.maxPosition(playlist.id) ?: -1) + 1
        val now = System.currentTimeMillis()
        playlistTrackDao.insert(
            PlaylistTrackCrossRef(
                playlistId = playlist.id,
                trackId = trackId,
                trackUri = entity?.contentUri.orEmpty(),
                position = nextPos,
                addedAtMs = now
            )
        )
        if (playlist.artworkUri.isBlank() && !entity?.artworkUri.isNullOrBlank()) {
            playlistDao.updateFallbackArtwork(playlist.id, entity!!.artworkUri, now)
        } else {
            playlistDao.touch(playlist.id, now)
        }
        true
    }

    suspend fun setPlaylistCustomCover(playlist: Playlist, imageUri: Uri): Playlist? = withContext(Dispatchers.IO) {
        val savedUri = playlistCoverStore.saveCustomCover(playlist.id, imageUri) ?: return@withContext null
        playlistDao.updateCustomCover(playlist.id, savedUri, System.currentTimeMillis())
        playlist.copy(customCoverUri = savedUri)
    }

    suspend fun removePlaylistCustomCover(playlist: Playlist): Playlist = withContext(Dispatchers.IO) {
        playlistCoverStore.removeCustomCover(playlist.id)
        playlistDao.updateCustomCover(playlist.id, "", System.currentTimeMillis())
        playlist.copy(customCoverUri = "")
    }

    suspend fun reorderPlaylistTrack(playlist: Playlist, fromIndex: Int, toIndex: Int): Playlist = withContext(Dispatchers.IO) {
        if (fromIndex == toIndex) return@withContext playlist
        if (playlist.isYouTubeReference) {
            if (fromIndex !in playlist.youtubeTracks.indices || toIndex !in playlist.youtubeTracks.indices) return@withContext playlist
            val mutable = playlist.youtubeTracks.toMutableList()
            val item = mutable.removeAt(fromIndex)
            mutable.add(toIndex, item)
            val updated = playlist.copy(youtubeTracks = mutable)
            playlistDao.upsert(updated.toEntity(json))
            return@withContext updated
        }

        val refs = playlistTrackDao.getForPlaylist(playlist.id).toMutableList()
        if (fromIndex !in refs.indices || toIndex !in refs.indices) return@withContext playlist
        val moved = refs.removeAt(fromIndex)
        refs.add(toIndex, moved)
        playlistTrackDao.replacePlaylistEntries(playlist.id, refs)
        playlistDao.touch(playlist.id, System.currentTimeMillis())
        playlist.copy(trackIds = refs.map { it.trackId })
    }

    suspend fun removeTrackFromPlaylist(playlist: Playlist, index: Int): Playlist = withContext(Dispatchers.IO) {
        if (playlist.isYouTubeReference) {
            if (index !in playlist.youtubeTracks.indices) return@withContext playlist
            val updated = playlist.copy(youtubeTracks = playlist.youtubeTracks.toMutableList().apply { removeAt(index) })
            playlistDao.upsert(updated.toEntity(json))
            return@withContext updated
        }

        val refs = playlistTrackDao.getForPlaylist(playlist.id).toMutableList()
        if (index !in refs.indices) return@withContext playlist
        refs.removeAt(index)
        playlistTrackDao.replacePlaylistEntries(playlist.id, refs)
        playlistDao.touch(playlist.id, System.currentTimeMillis())
        playlist.copy(trackIds = refs.map { it.trackId })
    }

    suspend fun renameTrack(track: AudioTrack, newTitle: String) = withContext(Dispatchers.IO) {
        val clean = newTitle.trim()
        if (clean.isEmpty()) return@withContext
        val updated = track.copy(title = clean, hasCustomTags = true)
        trackDao.upsertAll(listOf(updated.toEntity()))
    }

    /**
     * Updates a track's metadata tags (Title, Artist, Author/Album Artist, Album, Genre, Year) and optional
     * custom cover photo in Room, returning `(updatedTrack, newCoverJpegBytes)` for optional on-disk tag embedding.
     */
    suspend fun updateTrackTags(
        track: AudioTrack,
        request: TrackTagEditRequest
    ): Pair<AudioTrack, ByteArray?> = withContext(Dispatchers.IO) {
        var newArtworkUri = track.artworkUri
        var newCoverBytes: ByteArray? = null

        if (request.clearCover) {
            playlistCoverStore.removeTrackCover(track.id)
            newArtworkUri = ""
        } else if (!request.newCoverUri.isNullOrBlank()) {
            val saved = runCatching {
                playlistCoverStore.saveTrackCover(track.id, Uri.parse(request.newCoverUri))
            }.getOrNull()
            if (saved != null) {
                newArtworkUri = saved.first
                newCoverBytes = saved.second
            }
        }

        val cleanTitle = request.title.trim().ifBlank { track.title }
        val cleanArtist = request.artist.trim().ifBlank { "Unknown Artist" }
        val cleanAuthor = request.author.trim()
        val cleanAlbum = request.album.trim().ifBlank { "Unknown Album" }
        val cleanGenre = request.genre.trim()
        val cleanYear = request.year.trim().filter { it.isDigit() }.take(4)

        val updated = track.copy(
            title = cleanTitle,
            artist = cleanArtist,
            albumArtist = cleanAuthor.ifBlank { cleanArtist },
            composer = cleanAuthor,
            album = cleanAlbum,
            genre = cleanGenre,
            year = cleanYear,
            artworkUri = newArtworkUri,
            hasCustomTags = true
        )
        trackDao.upsertAll(listOf(updated.toEntity()))
        updated to newCoverBytes
    }

    suspend fun deleteTrack(track: AudioTrack) = withContext(Dispatchers.IO) {
        playlistCoverStore.removeTrackCover(track.id)
        if (track.path.isNotBlank()) {
            try { File(track.path).delete() } catch (_: Exception) {}
        }
        trackDao.deleteById(track.id)
    }
}

private fun TrackEntity.toDomain(): AudioTrack = AudioTrack(
    id = id,
    title = title,
    artist = artist,
    albumArtist = albumArtist,
    album = album,
    genre = genre,
    composer = composer,
    year = year,
    discNumber = discNumber,
    trackNumber = trackNumber,
    path = path,
    folderPath = folderPath,
    contentUri = contentUri,
    artworkUri = artworkUri,
    codec = codec,
    sampleRateHz = sampleRateHz,
    bitDepth = bitDepth,
    bitrateKbps = bitrateKbps,
    durationMs = durationMs,
    sizeBytes = sizeBytes,
    cueStartMs = cueStartMs,
    cueEndMs = cueEndMs,
    sourceType = runCatching { TrackSourceType.valueOf(sourceType) }.getOrDefault(TrackSourceType.LOCAL_FILE),
    youtubeVideoId = youtubeVideoId,
    isSavedLocally = isSavedLocally,
    dateAddedMs = dateAddedMs,
    hasCustomTags = hasCustomTags
)

private fun AudioTrack.toEntity(): TrackEntity = TrackEntity(
    id = id,
    title = title,
    artist = artist,
    albumArtist = albumArtist,
    album = album,
    genre = genre,
    composer = composer,
    year = year,
    discNumber = discNumber,
    trackNumber = trackNumber,
    path = path,
    folderPath = folderPath,
    contentUri = contentUri,
    artworkUri = artworkUri,
    codec = codec,
    sampleRateHz = sampleRateHz,
    bitDepth = bitDepth,
    bitrateKbps = bitrateKbps,
    durationMs = durationMs,
    sizeBytes = sizeBytes,
    cueStartMs = cueStartMs,
    cueEndMs = cueEndMs,
    sourceType = sourceType.name,
    youtubeVideoId = youtubeVideoId,
    isSavedLocally = isSavedLocally,
    dateAddedMs = dateAddedMs,
    hasCustomTags = hasCustomTags
)

private fun PlaylistEntity.toDomain(json: Json, orderedTrackIds: List<String>): Playlist = Playlist(
    id = id,
    name = name,
    isYouTubeReference = isYouTubeReference,
    youtubeListId = youtubeListId,
    sourceUrl = sourceUrl,
    artworkUri = artworkUri,
    customCoverUri = customCoverUri,
    trackIds = orderedTrackIds,
    youtubeTracks = runCatching { json.decodeFromString<List<AudioTrack>>(serializedYoutubeTracks) }.getOrDefault(emptyList()),
    updatedAtMs = updatedAtMs
)

private fun Playlist.toEntity(json: Json): PlaylistEntity = PlaylistEntity(
    id = id,
    name = name,
    isYouTubeReference = isYouTubeReference,
    youtubeListId = youtubeListId,
    sourceUrl = sourceUrl,
    artworkUri = artworkUri,
    customCoverUri = customCoverUri,
    serializedYoutubeTracks = json.encodeToString(youtubeTracks),
    updatedAtMs = System.currentTimeMillis()
)
