package com.markbolding.pixelsoma

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * Keeps trying when a stream that was playing drops out, such as on leaving Wi-Fi. By itself,
 * Media3 gives up after a handful of tries, a quarter of a minute or so.
 *
 * The retries happen inside the player, which stays in its buffering state meanwhile. That keeps
 * the service in the foreground and the phone awake enough to try again, and lets stop work as
 * usual. Until a station has played, Media3's own short patience applies, so a dead one says so soon.
 */
@OptIn(UnstableApi::class)
class Reconnect(private val player: () -> Player?) : DefaultLoadErrorHandlingPolicy(), Player.Listener {
    /** The current station has played. Read on the player's own thread as well as the main one. */
    @Volatile private var hasPlayed = false

    /** When it last had to start the stream over, and how many times in quick succession. */
    private var restarts = ArrayDeque<Long>()

    // ---- the connection fails: the player asks here whether to try again ----

    override fun getMinimumLoadableRetryCount(dataType: Int): Int =
        if (hasPlayed) Int.MAX_VALUE else super.getMinimumLoadableRetryCount(dataType)

    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val delay = super.getRetryDelayMsFor(info)
        if (!hasPlayed || delay == C.TIME_UNSET) return delay
        // The server answered and said no: it may be restarting, or the show may be over.
        val refused = info.exception is HttpDataSource.InvalidResponseCodeException
        return if (info.errorCount > (if (refused) REFUSED_TRIES else TRIES)) C.TIME_UNSET else delay
    }

    // ---- the stream stops some other way: start it over, live ----

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) hasPlayed = true
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        hasPlayed = false
        restarts.clear()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        val p = player() ?: return
        when (p.playbackState) {
            // The server closed the connection politely, which looks like the end of a song.
            Player.STATE_ENDED -> startOver(p)
            // Stopped by hand, or by the sleep timer.
            Player.STATE_IDLE -> if (p.playerError == null) hasPlayed = false
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        // Streams that come in pieces (BBC Radio 3 does) let old ones expire: after a gap, jump ahead to live.
        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) player()?.let { startOver(it) }
    }

    private fun startOver(p: Player) {
        if (!hasPlayed || !p.playWhenReady) return
        val now = android.os.SystemClock.elapsedRealtime()
        while (restarts.isNotEmpty() && now - restarts.first() > 60_000L) restarts.removeFirst()
        if (restarts.size >= 5) return   // it keeps ending, so it's over
        restarts.addLast(now)
        p.seekToDefaultPosition()
        p.prepare()
    }

    private companion object {
        /** Tries are at most 5 seconds apart, so this is ten minutes or more. */
        const val TRIES = 120
        /** Most of a minute. */
        const val REFUSED_TRIES = 12
    }
}
