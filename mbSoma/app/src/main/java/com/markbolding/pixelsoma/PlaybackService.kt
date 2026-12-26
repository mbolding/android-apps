package com.markbolding.pixelsoma

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Owns the player. Media3 turns this into a foreground service with the
 * standard media notification while something plays, and exposes it to the
 * lock screen, Bluetooth headsets, Android Auto and the app's own controller.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val reconnect = Reconnect { session?.player }
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setLoadErrorHandlingPolicy(reconnect))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true                                // pause for calls and other apps
            )
            .setHandleAudioBecomingNoisy(true)      // pause when headphones come out
            .setWakeMode(C.WAKE_MODE_NETWORK)       // keep Wi-Fi and CPU awake while streaming
            .build()
        player.addListener(reconnect)
        SleepTimer.stopPlaying = { player.stop() }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        session = MediaSession.Builder(this, player).setSessionActivity(open).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiping the app away stops the service unless music is playing. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        SleepTimer.set(0)
        SleepTimer.stopPlaying = null
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
