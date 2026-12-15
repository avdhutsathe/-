package com.ats.music

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** फोन लॉक / ॲप बंद असतानाही गाणी चालू ठेवणारी सेवा (notification व lock screen controls सह). */
class MusicService : MediaSessionService() {

    private var session: MediaSession? = null

    companion object {
        @Volatile var player: ExoPlayer? = null
            private set

        private val handler = Handler(Looper.getMainLooper())
        private val sleep = Runnable { player?.pause(); sleepAt = 0L }
        var sleepAt = 0L
            private set

        /** Sleep timer: minutes = 0 म्हणजे बंद. */
        fun setSleep(minutes: Int) {
            handler.removeCallbacks(sleep)
            if (minutes <= 0) { sleepAt = 0L; return }
            sleepAt = System.currentTimeMillis() + minutes * 60_000L
            handler.postDelayed(sleep, minutes * 60_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val p = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)   // headphone काढले की थांबते
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player = p

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, NowPlayingActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        session = MediaSession.Builder(this, p)
            .setSessionActivity(open)
            .setCallback(object : MediaSession.Callback {
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>
                ): ListenableFuture<MutableList<MediaItem>> {
                    val fixed = mediaItems.map { mi ->
                        if (mi.localConfiguration == null && mi.requestMetadata.mediaUri != null)
                            mi.buildUpon().setUri(mi.requestMetadata.mediaUri).build()
                        else mi
                    }.toMutableList()
                    return Futures.immediateFuture(fixed)
                }
            })
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        setSleep(0)
        session?.run { player.release(); release() }
        session = null
        player = null
        super.onDestroy()
    }
}
