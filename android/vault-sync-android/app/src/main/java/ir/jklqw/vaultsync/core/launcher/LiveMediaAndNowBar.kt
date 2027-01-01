package ir.jklqw.vaultsync.core.launcher

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LiveMediaState(
    val hasActiveSession: Boolean = false,
    val isPlaying: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val packageName: String = ""
)

sealed class NowBarActivity {
    data class ActiveCall(val number: String, val stateLabel: String) : NowBarActivity()
    data class FocusSession(val modeLabel: String, val remainingFormatted: String, val progress: Float, val running: Boolean) : NowBarActivity()
    data class PlayingMedia(val media: LiveMediaState) : NowBarActivity()
    data class SyncingVault(val label: String) : NowBarActivity()
}

/**
 * Pure Kotlin priority resolver for the One UI 7-inspired Now Bar pill (JUnit testable):
 * Priority order: Live Call > Active Focus/Pomodoro > Playing Media > Background Sync.
 */
object NowBarPriorityLogic {

    fun resolveTopActivity(
        activeCallNumber: String?,
        activeCallState: String?,
        focusActive: Boolean,
        focusLabel: String,
        focusRemaining: String,
        focusProgress: Float,
        focusRunning: Boolean,
        media: LiveMediaState,
        syncBusy: Boolean
    ): NowBarActivity? {
        if (!activeCallNumber.isNullOrBlank()) {
            return NowBarActivity.ActiveCall(activeCallNumber, activeCallState.orEmpty().ifBlank { "ACTIVE" })
        }
        if (focusActive) {
            return NowBarActivity.FocusSession(focusLabel, focusRemaining, focusProgress.coerceIn(0f, 1f), focusRunning)
        }
        if (media.hasActiveSession && media.title.isNotBlank()) {
            return NowBarActivity.PlayingMedia(media)
        }
        if (syncBusy) {
            return NowBarActivity.SyncingVault("Encrypting & syncing Vault...")
        }
        return null
    }
}

/**
 * Zero-dependency Android MediaSessionManager + AudioManager fallback controller.
 * - When Notification Access is enabled, reads exact track title, artist & playback state from active sessions.
 * - Even without Notification Access, Play/Pause/Prev/Next dispatch standard hardware media key events cleanly!
 */
object LiveMediaController {

    private val _mediaState = MutableStateFlow(LiveMediaState())
    val mediaState: StateFlow<LiveMediaState> = _mediaState.asStateFlow()

    @Volatile
    private var activeController: MediaController? = null

    fun refreshFromSessions(context: Context) {
        val msm = context.applicationContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return
        val listenerComp = ComponentName(context.applicationContext, VaultNotificationListenerService::class.java)
        val controllers = runCatching { msm.getActiveSessions(listenerComp) }.getOrNull() ?: return

        val chosen = controllers.firstOrNull { c ->
            c.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: controllers.firstOrNull { c ->
            val st = c.playbackState?.state
            st == PlaybackState.STATE_PAUSED || st == PlaybackState.STATE_BUFFERING
        } ?: controllers.firstOrNull()

        activeController = chosen
        if (chosen == null) {
            _mediaState.value = LiveMediaState()
            return
        }

        val meta = chosen.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim()
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.trim().orEmpty()
        val playing = chosen.playbackState?.state == PlaybackState.STATE_PLAYING

        _mediaState.value = LiveMediaState(
            hasActiveSession = true,
            isPlaying = playing,
            title = title.ifBlank { chosen.packageName.substringAfterLast('.') },
            artist = artist,
            packageName = chosen.packageName
        )
    }

    fun playPause(context: Context) {
        val ctrl = activeController
        if (ctrl != null) {
            val isPlaying = ctrl.playbackState?.state == PlaybackState.STATE_PLAYING
            runCatching {
                if (isPlaying) ctrl.transportControls.pause() else ctrl.transportControls.play()
                refreshFromSessions(context)
                return
            }
        }
        dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
    }

    fun skipNext(context: Context) {
        activeController?.let { ctrl ->
            runCatching {
                ctrl.transportControls.skipToNext()
                refreshFromSessions(context)
                return
            }
        }
        dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    fun skipPrevious(context: Context) {
        activeController?.let { ctrl ->
            runCatching {
                ctrl.transportControls.skipToPrevious()
                refreshFromSessions(context)
                return
            }
        }
        dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    private fun dispatchMediaKey(context: Context, keyCode: Int) {
        runCatching {
            val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        }
    }
}
