package ir.jklqw.vaultsync.core.launcher

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class FocusTimerState(
    val modeLabel: String = "Focus",
    val totalSeconds: Int = 25 * 60,
    val remainingSeconds: Int = 25 * 60,
    val isRunning: Boolean = false,
    val isActive: Boolean = false,
    val completedSessions: Int = 0
) {
    val progress: Float
        get() = if (totalSeconds <= 0) 0f
        else ((totalSeconds - remainingSeconds).toFloat() / totalSeconds.toFloat()).coerceIn(0f, 1f)

    val formattedRemaining: String
        get() {
            val s = remainingSeconds.coerceAtLeast(0)
            val m = s / 60
            val rem = s % 60
            return "${m.toString().padStart(2, '0')}:${rem.toString().padStart(2, '0')}"
        }
}

/**
 * Pure Kotlin Focus / Pomodoro state machine (JUnit testable).
 */
object FocusTimerLogic {

    fun startPreset(current: FocusTimerState, minutes: Int, label: String): FocusTimerState {
        val secs = (minutes * 60).coerceAtLeast(60)
        return current.copy(
            modeLabel = label,
            totalSeconds = secs,
            remainingSeconds = secs,
            isRunning = true,
            isActive = true
        )
    }

    fun togglePause(current: FocusTimerState): FocusTimerState {
        if (!current.isActive) {
            return startPreset(current, 25, "Focus")
        }
        return current.copy(isRunning = !current.isRunning)
    }

    fun stop(current: FocusTimerState): FocusTimerState =
        current.copy(
            remainingSeconds = current.totalSeconds,
            isRunning = false,
            isActive = false
        )

    fun tickOneSecond(current: FocusTimerState): FocusTimerState {
        if (!current.isActive || !current.isRunning) return current
        val next = current.remainingSeconds - 1
        return if (next <= 0) {
            current.copy(
                remainingSeconds = 0,
                isRunning = false,
                isActive = false,
                completedSessions = current.completedSessions + 1
            )
        } else {
            current.copy(remainingSeconds = next)
        }
    }
}

/**
 * Zero-dependency native Android hardware controls for Quick Control Center & Edge Panel:
 * - Flashlight (Torch) via CameraManager
 * - Media Volume & Ringer Mode via AudioManager
 * - Volatile RAM-only Clipboard Quick History (0 disk persistence, wiped on clear/lock)
 */
object DeviceQuickControls {

    private val _torchEnabled = MutableStateFlow(false)
    val torchEnabled: StateFlow<Boolean> = _torchEnabled.asStateFlow()

    private val _ramClipboard = MutableStateFlow<List<String>>(emptyList())
    val ramClipboard: StateFlow<List<String>> = _ramClipboard.asStateFlow()

    fun toggleTorch(context: Context): Boolean {
        val cm = context.applicationContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return false
        return try {
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return false
            val target = !_torchEnabled.value
            cm.setTorchMode(cameraId, target)
            _torchEnabled.value = target
            true
        } catch (_: Exception) {
            false
        }
    }

    fun getMediaVolumeRatio(context: Context): Float {
        return try {
            val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 0.5f
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            (cur.toFloat() / max.toFloat()).coerceIn(0f, 1f)
        } catch (_: Exception) {
            0.5f
        }
    }

    fun setMediaVolumeRatio(context: Context, ratio: Float) {
        runCatching {
            val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val target = (ratio.coerceIn(0f, 1f) * max).toInt()
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
    }

    fun getRingerModeLabel(context: Context): String {
        return try {
            val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "Sound"
            when (am.ringerMode) {
                AudioManager.RINGER_MODE_SILENT -> "Silent"
                AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
                else -> "Sound"
            }
        } catch (_: Exception) {
            "Sound"
        }
    }

    fun cycleRingerMode(context: Context): String {
        return try {
            val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "Sound"
            val next = when (am.ringerMode) {
                AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
                AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
                else -> AudioManager.RINGER_MODE_NORMAL
            }
            am.ringerMode = next
            getRingerModeLabel(context)
        } catch (_: Exception) {
            getRingerModeLabel(context)
        }
    }

    fun recordVolatileClip(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val cur = _ramClipboard.value.filterNot { it == clean }
        _ramClipboard.value = (listOf(clean.take(180)) + cur).take(8)
    }

    fun clearVolatileClipboard() {
        _ramClipboard.value = emptyList()
    }
}
