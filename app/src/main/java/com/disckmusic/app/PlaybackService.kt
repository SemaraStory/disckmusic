package com.disckmusic.app

import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Pemutar latar belakang ala Metrolist: lagu tetap jalan saat layar mati
 * atau pindah aplikasi, lengkap dengan kontrol di notifikasi.
 * Alamat lagu ditulis disckmusic://VIDEOID, alamat audio aslinya
 * dicari di sini tepat sebelum diputar.
 */
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val resolvingFactory = ResolvingDataSource.Factory(
            DefaultDataSource.Factory(this)
        ) { dataSpec ->
            val uri = dataSpec.uri
            if (uri.scheme == "disckmusic") {
                val videoId = uri.host ?: uri.lastPathSegment ?: ""
                val audioUrl = MusicApi.resolveAudioUrlBlocking(videoId, Store.proxy(this))
                if (audioUrl != null) dataSpec.withUri(Uri.parse(audioUrl)) else dataSpec
            } else {
                dataSpec
            }
        }
        val player = ExoPlayer.Builder(this)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(2_000, 30_000, 500, 1_000)
                    .build()
            )
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setMediaSourceFactory(DefaultMediaSourceFactory(resolvingFactory))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
