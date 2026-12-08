package com.mizz.player.library.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Stores user-chosen custom playlist cover thumbnails inside app-private storage (`filesDir/playlist_covers/`).
 * Never creates public folders or modifies/moves any user audio files on device storage.
 */
@Singleton
class PlaylistCoverStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun saveCustomCover(playlistId: String, imageUri: Uri): String? {
        return try {
            val rawBmp = context.contentResolver.openInputStream(imageUri)?.use { BitmapFactory.decodeStream(it) }
                ?: return null
            val side = min(rawBmp.width, rawBmp.height)
            val x = (rawBmp.width - side) / 2
            val y = (rawBmp.height - side) / 2
            val cropped = Bitmap.createBitmap(rawBmp, x, y, side, side)
            val targetSize = min(side, 1024)
            val finalBmp = if (targetSize < side) Bitmap.createScaledBitmap(cropped, targetSize, targetSize, true) else cropped

            val coversDir = File(context.filesDir, "playlist_covers").apply { if (!exists()) mkdirs() }
            val safeId = playlistId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            val destFile = File(coversDir, "${safeId}_${System.currentTimeMillis()}.jpg")

            // Remove older cover versions for this playlist so image cache refreshes immediately
            coversDir.listFiles()?.filter { it.name.startsWith("${safeId}_") }?.forEach { it.delete() }

            FileOutputStream(destFile).use { fos ->
                finalBmp.compress(Bitmap.CompressFormat.JPEG, 90, fos)
                fos.flush()
            }

            if (finalBmp !== cropped) finalBmp.recycle()
            if (cropped !== rawBmp) cropped.recycle()
            rawBmp.recycle()

            Uri.fromFile(destFile).toString()
        } catch (_: Exception) {
            null
        }
    }

    fun removeCustomCover(playlistId: String) {
        val coversDir = File(context.filesDir, "playlist_covers")
        val safeId = playlistId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        coversDir.listFiles()?.filter { it.name.startsWith("${safeId}_") }?.forEach { it.delete() }
    }

    /**
     * Center-crops and saves a custom track cover JPEG inside `filesDir/track_covers/` (up to 1024x1024).
     * Returns `(fileUriString, jpegBytes)` so callers can both display it via Coil and embed it in MP3/M4A tags.
     */
    fun saveTrackCover(trackId: String, imageUri: Uri): Pair<String, ByteArray>? {
        return try {
            val rawBmp = context.contentResolver.openInputStream(imageUri)?.use { BitmapFactory.decodeStream(it) }
                ?: return null
            val side = min(rawBmp.width, rawBmp.height)
            val x = (rawBmp.width - side) / 2
            val y = (rawBmp.height - side) / 2
            val cropped = Bitmap.createBitmap(rawBmp, x, y, side, side)
            val targetSize = min(side, 1024)
            val finalBmp = if (targetSize < side) Bitmap.createScaledBitmap(cropped, targetSize, targetSize, true) else cropped

            val baos = ByteArrayOutputStream()
            finalBmp.compress(Bitmap.CompressFormat.JPEG, 90, baos)
            val jpegBytes = baos.toByteArray()

            if (finalBmp !== cropped) finalBmp.recycle()
            if (cropped !== rawBmp) cropped.recycle()
            rawBmp.recycle()

            val coversDir = File(context.filesDir, "track_covers").apply { if (!exists()) mkdirs() }
            val safeId = trackId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            val destFile = File(coversDir, "${safeId}_${System.currentTimeMillis()}.jpg")
            coversDir.listFiles()?.filter { it.name.startsWith("${safeId}_") }?.forEach { it.delete() }
            FileOutputStream(destFile).use { fos ->
                fos.write(jpegBytes)
                fos.flush()
            }
            Uri.fromFile(destFile).toString() to jpegBytes
        } catch (_: Exception) {
            null
        }
    }

    fun removeTrackCover(trackId: String) {
        val coversDir = File(context.filesDir, "track_covers")
        val safeId = trackId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        coversDir.listFiles()?.filter { it.name.startsWith("${safeId}_") }?.forEach { it.delete() }
    }
}
