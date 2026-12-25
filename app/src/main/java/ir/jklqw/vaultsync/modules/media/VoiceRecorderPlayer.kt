package ir.jklqw.vaultsync.modules.media

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import java.io.File
import java.util.UUID

/**
 * Zero-dependency voice message recorder & player using Android platform APIs.
 * Stores recordings strictly inside app-private `filesDir/chat_media/`.
 */
class VoiceRecorderHelper(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var startedAtMs: Long = 0L

    fun startRecording(): File {
        stopAndCancel()
        val dir = File(context.filesDir, "chat_media").apply { mkdirs() }
        val outFile = File(dir, "voice_${UUID.randomUUID()}.m4a")
        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        mr.setAudioSource(MediaRecorder.AudioSource.MIC)
        mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        mr.setAudioEncodingBitRate(64_000)
        mr.setAudioSamplingRate(22_050)
        mr.setOutputFile(outFile.absolutePath)
        mr.prepare()
        mr.start()

        recorder = mr
        currentFile = outFile
        startedAtMs = System.currentTimeMillis()
        return outFile
    }

    /** Stops recording and returns (file, durationSec), or null if failed/too short. */
    fun stopRecording(): Pair<File, Int>? {
        val mr = recorder ?: return null
        val file = currentFile ?: return null
        val durationSec = ((System.currentTimeMillis() - startedAtMs) / 1000L).toInt().coerceAtLeast(1)
        return try {
            mr.stop()
            mr.release()
            recorder = null
            currentFile = null
            if (file.exists() && file.length() > 0L) file to durationSec else null
        } catch (_: Exception) {
            runCatching { mr.release() }
            runCatching { file.delete() }
            recorder = null
            currentFile = null
            null
        }
    }

    fun stopAndCancel() {
        recorder?.let { mr ->
            runCatching { mr.stop() }
            runCatching { mr.release() }
        }
        recorder = null
        currentFile?.let { runCatching { it.delete() } }
        currentFile = null
    }
}

object VoiceAudioPlayer {
    private var player: MediaPlayer? = null
    private var playingPath: String? = null

    fun toggle(path: String, onStateChanged: (playingPath: String?) -> Unit) {
        if (playingPath == path) {
            stop()
            onStateChanged(null)
            return
        }
        stop()
        val f = File(path)
        if (!f.exists()) {
            onStateChanged(null)
            return
        }
        try {
            val mp = MediaPlayer().apply {
                setDataSource(path)
                setOnCompletionListener {
                    stop()
                    onStateChanged(null)
                }
                prepare()
                start()
            }
            player = mp
            playingPath = path
            onStateChanged(path)
        } catch (_: Exception) {
            stop()
            onStateChanged(null)
        }
    }

    fun stop() {
        player?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        player = null
        playingPath = null
    }
}
