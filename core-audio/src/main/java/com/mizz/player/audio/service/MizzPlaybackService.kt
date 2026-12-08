package com.mizz.player.audio.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.IBinder
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Foreground Media Playback Service publishing lock-screen & shade media controls
 * with album artwork, transport actions, and seek bar synchronized with the C++20 native engine.
 */
class MizzPlaybackService : Service() {

    companion object {
        const val CHANNEL_ID = "mizz_audiophile_playback"
        const val NOTIF_ID = 204

        const val ACTION_UPDATE = "com.mizz.player.audio.ACTION_UPDATE"
        const val ACTION_STOP = "com.mizz.player.audio.ACTION_STOP"
        const val ACTION_TOGGLE = "com.mizz.player.audio.ACTION_TOGGLE"
        const val ACTION_NEXT = "com.mizz.player.audio.ACTION_NEXT"
        const val ACTION_PREV = "com.mizz.player.audio.ACTION_PREV"

        @Volatile
        var commandListener: ((String, Long) -> Unit)? = null
    }

    private var mediaSession: MediaSession? = null
    private var notifManager: NotificationManager? = null
    private val artExecutor = Executors.newSingleThreadExecutor()

    private var currentTitle = "Mizz"
    private var currentArtist = "feel free"
    private var currentArtUri = ""
    private var currentArtBitmap: Bitmap? = null
    private var isPlaying = false
    private var positionMs = 0L
    private var durationMs = 0L

    override fun onCreate() {
        super.onCreate()
        notifManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createChannel()
        initSession()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Mizz Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Lock screen & background audiophile playback controls"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notifManager?.createNotificationChannel(channel)
        }
    }

    private fun initSession() {
        mediaSession = MediaSession(this, "MizzAudiophileSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { commandListener?.invoke("play", 0L) }
                override fun onPause() { commandListener?.invoke("pause", 0L) }
                override fun onSkipToNext() { commandListener?.invoke("next", 0L) }
                override fun onSkipToPrevious() { commandListener?.invoke("prev", 0L) }
                override fun onSeekTo(pos: Long) { commandListener?.invoke("seek", pos) }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> commandListener?.invoke("toggle", 0L)
            ACTION_NEXT -> commandListener?.invoke("next", 0L)
            ACTION_PREV -> commandListener?.invoke("prev", 0L)
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                currentTitle = intent.getStringExtra("title") ?: currentTitle
                currentArtist = intent.getStringExtra("artist") ?: currentArtist
                isPlaying = intent.getBooleanExtra("isPlaying", false)
                positionMs = intent.getLongExtra("positionMs", 0L)
                durationMs = intent.getLongExtra("durationMs", 0L)
                val newArt = intent.getStringExtra("artUri") ?: ""
                if (newArt != currentArtUri) {
                    currentArtUri = newArt
                    loadArtworkAsync(newArt)
                }
                publishNotification()
            }
        }
        return START_STICKY
    }

    private fun loadArtworkAsync(artUri: String) {
        artExecutor.execute {
            val bmp = try {
                when {
                    artUri.startsWith("http://") || artUri.startsWith("https://") -> {
                        val conn = (URL(artUri).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 5000
                            readTimeout = 5000
                        }
                        try {
                            if (conn.responseCode == 200) BitmapFactory.decodeStream(conn.inputStream) else null
                        } finally {
                            conn.disconnect()
                        }
                    }
                    artUri.startsWith("file://") -> {
                        val path = Uri.parse(artUri).path
                        if (!path.isNullOrBlank() && File(path).exists()) BitmapFactory.decodeFile(path) else null
                    }
                    artUri.startsWith("content://") -> {
                        contentResolver.openInputStream(Uri.parse(artUri))?.use { BitmapFactory.decodeStream(it) }
                    }
                    else -> null
                }
            } catch (_: Exception) {
                null
            }
            currentArtBitmap = bmp
            publishNotification()
        }
    }

    private fun publishNotification() {
        val session = mediaSession ?: return
        try {
            val metaBuilder = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, currentTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, currentArtist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs.coerceAtLeast(1000L))
            currentArtBitmap?.let {
                metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it)
                metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_ART, it)
            }
            session.setMetadata(metaBuilder.build())

            val actions = PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                PlaybackState.ACTION_SEEK_TO

            session.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(actions)
                    .setState(
                        if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                        positionMs,
                        if (isPlaying) 1.0f else 0.0f
                    )
                    .build()
            )

            val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val contentPi = launchIntent?.let { PendingIntent.getActivity(this, 10, it, piFlags) }
            val prevPi = PendingIntent.getService(this, 11, Intent(this, MizzPlaybackService::class.java).setAction(ACTION_PREV), piFlags)
            val togglePi = PendingIntent.getService(this, 12, Intent(this, MizzPlaybackService::class.java).setAction(ACTION_TOGGLE), piFlags)
            val nextPi = PendingIntent.getService(this, 13, Intent(this, MizzPlaybackService::class.java).setAction(ACTION_NEXT), piFlags)

            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }

            builder.setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(currentTitle)
                .setContentText(currentArtist)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(isPlaying)
                .setShowWhen(false)
                .apply {
                    contentPi?.let { setContentIntent(it) }
                    currentArtBitmap?.let { setLargeIcon(it) }
                }
                .addAction(Notification.Action.Builder(android.R.drawable.ic_media_previous, "Previous", prevPi).build())
                .addAction(
                    Notification.Action.Builder(
                        if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                        if (isPlaying) "Pause" else "Play",
                        togglePi
                    ).build()
                )
                .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next, "Next", nextPi).build())
                .setStyle(
                    Notification.MediaStyle()
                        .setMediaSession(session.sessionToken)
                        .setShowActionsInCompactView(0, 1, 2)
                )

            val notif = builder.build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (_: Exception) {
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        mediaSession?.isActive = false
        mediaSession?.release()
        artExecutor.shutdownNow()
    }
}
