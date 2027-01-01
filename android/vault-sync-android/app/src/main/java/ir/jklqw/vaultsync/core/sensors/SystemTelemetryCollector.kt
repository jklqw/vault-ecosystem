package ir.jklqw.vaultsync.core.sensors

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.BatteryManager
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.view.Choreographer
import java.io.File
import kotlin.math.roundToInt

data class SystemTelemetrySnapshot(
    val cpuPercent: Float = 0f,
    val coreCount: Int = 1,
    val coreLoadPercents: List<Float> = emptyList(),
    val curAvgFreqMhz: Int = 0,
    val maxFreqMhz: Int = 0,
    val cpuHistory: List<Float> = emptyList(),
    val gpuName: String = "GPU",
    val gpuVendor: String = "",
    val gpuPercent: Float? = null,
    val gpuRenderPercent: Float = 0f,
    val fps: Int = 60,
    val frameTimeMs: Float = 16.6f,
    val gpuHistory: List<Float> = emptyList(),
    val ramUsedMb: Long = 0L,
    val ramTotalMb: Long = 0L,
    val storageUsedGb: Float = 0f,
    val storageTotalGb: Float = 0f,
    val batteryPercent: Int = 0,
    val batteryTempC: Float = 0f,
    val batteryVoltageMv: Int = 0,
    val batteryCurrentMa: Int = 0,
    val isCharging: Boolean = false,
    val rxBytesPerSec: Long = 0L,
    val txBytesPerSec: Long = 0L
) {
    val ramRatio: Float
        get() = if (ramTotalMb > 0L) (ramUsedMb.toFloat() / ramTotalMb.toFloat()).coerceIn(0f, 1f) else 0f
    val storageRatio: Float
        get() = if (storageTotalGb > 0f) (storageUsedGb / storageTotalGb).coerceIn(0f, 1f) else 0f
}

/**
 * Pure Kotlin math & formatting helpers for system telemetry (JUnit testable).
 */
object SystemTelemetryLogic {

    fun computeCoreUsagePercent(curKhz: Long, minKhz: Long, maxKhz: Long): Float {
        if (maxKhz <= 0L || curKhz <= 0L) return 0f
        if (maxKhz <= minKhz) return ((curKhz.toFloat() / maxKhz.toFloat()) * 100f).coerceIn(0f, 100f)
        val normalized = (curKhz - minKhz).toFloat() / (maxKhz - minKhz).toFloat()
        // Keep a small idle floor when core is online at min freq
        return (10f + normalized.coerceIn(0f, 1f) * 90f).coerceIn(0f, 100f)
    }

    fun estimateCpuUsage(coreLoads: List<Float>, fallbackProcessPercent: Float): Float {
        val active = coreLoads.filter { it > 0f }
        return if (active.isNotEmpty()) {
            active.average().toFloat().coerceIn(0f, 100f)
        } else {
            fallbackProcessPercent.coerceIn(0f, 100f)
        }
    }

    fun computeRenderLoadPercent(sysfsGpuPercent: Float?, frameTimeMs: Float): Float {
        if (sysfsGpuPercent != null) return sysfsGpuPercent.coerceIn(0f, 100f)
        val budget = (frameTimeMs / 16.67f) * 100f
        return budget.coerceIn(4f, 100f)
    }

    fun appendHistory(history: List<Float>, nextValue: Float, maxPoints: Int = 20): List<Float> {
        val list = if (history.size >= maxPoints) history.drop(history.size - maxPoints + 1) else history
        return list + nextValue.coerceIn(0f, 100f)
    }

    fun formatSpeedBytesPerSec(bytesPerSec: Long): String {
        val b = bytesPerSec.coerceAtLeast(0L)
        return when {
            b < 1024L -> "${b} B/s"
            b < 1024L * 1024L -> "${"%.1f".format(b / 1024.0)} KB/s"
            else -> "${"%.2f".format(b / (1024.0 * 1024.0))} MB/s"
        }
    }
}

/**
 * Zero-dependency, non-root hardware telemetry collector for Android 8+:
 * - CPU: per-core sysfs cpufreq scaling + Process CPU time fallback
 * - GPU: EGL/GLES renderer probe + Adreno/Mali sysfs busy percentage (when readable) + live Choreographer FPS/FrameTime
 * - RAM & Disk: ActivityManager + StatFs
 * - Battery & Thermal: ACTION_BATTERY_CHANGED + BatteryManager current
 * - Network Speed: TrafficStats delta bytes/sec
 */
class SystemTelemetryCollector(private val context: Context) {

    private var lastWallMs: Long = SystemClock.elapsedRealtime()
    private var lastProcCpuMs: Long = Process.getElapsedCpuTime()
    private var lastRxBytes: Long = safeTrafficBytes { TrafficStats.getTotalRxBytes() }
    private var lastTxBytes: Long = safeTrafficBytes { TrafficStats.getTotalTxBytes() }

    private var cpuHistory: List<Float> = emptyList()
    private var gpuHistory: List<Float> = emptyList()

    private val gpuInfo: Pair<String, String> by lazy { probeGpuIdentity() }

    @Volatile
    private var measuredFps: Int = 60

    @Volatile
    private var measuredFrameMs: Float = 16.6f

    private var lastFrameNs: Long = 0L
    private var frameCountInWindow: Int = 0
    private var windowStartNs: Long = 0L
    private var monitoringFrames: Boolean = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!monitoringFrames) return
            if (lastFrameNs > 0L) {
                val deltaMs = (frameTimeNanos - lastFrameNs) / 1_000_000f
                if (deltaMs in 1f..200f) {
                    measuredFrameMs = measuredFrameMs * 0.8f + deltaMs * 0.2f
                }
            }
            lastFrameNs = frameTimeNanos
            if (windowStartNs == 0L) windowStartNs = frameTimeNanos
            frameCountInWindow += 1
            val elapsedNs = frameTimeNanos - windowStartNs
            if (elapsedNs >= 1_000_000_000L) {
                measuredFps = ((frameCountInWindow * 1_000_000_000L) / elapsedNs).toInt().coerceIn(1, 240)
                frameCountInWindow = 0
                windowStartNs = frameTimeNanos
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun startFrameMonitor() {
        if (monitoringFrames) return
        monitoringFrames = true
        lastFrameNs = 0L
        windowStartNs = 0L
        frameCountInWindow = 0
        runCatching { Choreographer.getInstance().postFrameCallback(frameCallback) }
    }

    fun stopFrameMonitor() {
        monitoringFrames = false
        runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
    }

    fun sample(): SystemTelemetrySnapshot {
        val nowWall = SystemClock.elapsedRealtime()
        val dtMs = (nowWall - lastWallMs).coerceAtLeast(250L)

        // 1. CPU cores & frequencies
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val coreLoads = ArrayList<Float>(cores)
        var curSumKhz = 0L
        var curReadableCount = 0
        var maxFreqKhz = 0L

        for (i in 0 until minOf(cores, 12)) {
            val cur = readLongFile("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq")
            val max = readLongFile("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
                ?: readLongFile("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_max_freq")
            val min = readLongFile("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_min_freq") ?: 0L
            if (max != null && max > maxFreqKhz) maxFreqKhz = max
            if (cur != null && max != null && max > 0L) {
                curSumKhz += cur
                curReadableCount += 1
                coreLoads.add(SystemTelemetryLogic.computeCoreUsagePercent(cur, min, max))
            } else {
                coreLoads.add(0f)
            }
        }

        val nowProcCpu = Process.getElapsedCpuTime()
        val procDelta = (nowProcCpu - lastProcCpuMs).coerceAtLeast(0L)
        val fallbackProcPercent = ((procDelta.toFloat() / dtMs.toFloat()) * 100f / cores.toFloat()).coerceIn(2f, 100f)
        lastProcCpuMs = nowProcCpu

        val cpuPct = SystemTelemetryLogic.estimateCpuUsage(coreLoads, fallbackProcPercent)
        val curAvgMhz = if (curReadableCount > 0) ((curSumKhz / curReadableCount) / 1000L).toInt() else 0
        val maxMhz = (maxFreqKhz / 1000L).toInt()
        cpuHistory = SystemTelemetryLogic.appendHistory(cpuHistory, cpuPct)

        // 2. GPU sysfs + render metrics
        val sysfsGpu = readGpuBusyPercent()
        val gpuRenderPct = SystemTelemetryLogic.computeRenderLoadPercent(sysfsGpu, measuredFrameMs)
        gpuHistory = SystemTelemetryLogic.appendHistory(gpuHistory, gpuRenderPct)

        // 3. RAM & Storage
        var ramUsedMb = 0L
        var ramTotalMb = 0L
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            ramTotalMb = mi.totalMem / (1024L * 1024L)
            ramUsedMb = ((mi.totalMem - mi.availMem).coerceAtLeast(0L)) / (1024L * 1024L)
        }

        var storageUsedGb = 0f
        var storageTotalGb = 0f
        runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            val gb = 1024.0 * 1024.0 * 1024.0
            storageTotalGb = (stat.totalBytes.toDouble() / gb).toFloat()
            storageUsedGb = ((stat.totalBytes - stat.availableBytes).coerceAtLeast(0L).toDouble() / gb).toFloat()
        }

        // 4. Battery & Thermal
        var battPct = 0
        var battTempC = 0f
        var battVoltMv = 0
        var isCharging = false
        var battCurrentMa = 0
        runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (intent != null) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                if (level >= 0) battPct = (level * 100) / scale
                battTempC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
                battVoltMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            }
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val microAmps = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
            battCurrentMa = (microAmps / 1000f).roundToInt()
        }

        // 5. Live Network Speed
        val curRx = safeTrafficBytes { TrafficStats.getTotalRxBytes() }
        val curTx = safeTrafficBytes { TrafficStats.getTotalTxBytes() }
        val dtSec = (dtMs / 1000.0).coerceAtLeast(0.25)
        val rxSpeed = if (curRx >= lastRxBytes) ((curRx - lastRxBytes) / dtSec).toLong() else 0L
        val txSpeed = if (curTx >= lastTxBytes) ((curTx - lastTxBytes) / dtSec).toLong() else 0L
        lastRxBytes = curRx
        lastTxBytes = curTx
        lastWallMs = nowWall

        return SystemTelemetrySnapshot(
            cpuPercent = cpuPct,
            coreCount = cores,
            coreLoadPercents = coreLoads,
            curAvgFreqMhz = curAvgMhz,
            maxFreqMhz = maxMhz,
            cpuHistory = cpuHistory,
            gpuName = gpuInfo.first,
            gpuVendor = gpuInfo.second,
            gpuPercent = sysfsGpu,
            gpuRenderPercent = gpuRenderPct,
            fps = measuredFps,
            frameTimeMs = measuredFrameMs,
            gpuHistory = gpuHistory,
            ramUsedMb = ramUsedMb,
            ramTotalMb = ramTotalMb,
            storageUsedGb = storageUsedGb,
            storageTotalGb = storageTotalGb,
            batteryPercent = battPct,
            batteryTempC = battTempC,
            batteryVoltageMv = battVoltMv,
            batteryCurrentMa = battCurrentMa,
            isCharging = isCharging,
            rxBytesPerSec = rxSpeed,
            txBytesPerSec = txSpeed
        )
    }

    private fun readLongFile(path: String): Long? {
        return try {
            val f = File(path)
            if (!f.canRead()) return null
            f.readText().trim().toLongOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun readGpuBusyPercent(): Float? {
        val candidates = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/kgsl/kgsl-3d0/gpubusy",
            "/sys/class/misc/mali0/device/utilisation",
            "/sys/devices/platform/mali/utilisation",
            "/sys/kernel/gpu/gpu_busy"
        )
        for (path in candidates) {
            try {
                val f = File(path)
                if (!f.canRead()) continue
                val raw = f.readText().trim()
                if (raw.isEmpty()) continue
                if (raw.contains("%")) {
                    raw.replace("%", "").trim().toFloatOrNull()?.let { return it.coerceIn(0f, 100f) }
                }
                val parts = raw.split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (parts.size == 2) {
                    val busy = parts[0].toFloatOrNull()
                    val total = parts[1].toFloatOrNull()
                    if (busy != null && total != null && total > 0f) {
                        return ((busy / total) * 100f).coerceIn(0f, 100f)
                    }
                }
                parts.firstOrNull()?.toFloatOrNull()?.let { return it.coerceIn(0f, 100f) }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun probeGpuIdentity(): Pair<String, String> {
        return try {
            val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val vers = IntArray(2)
            if (!EGL14.eglInitialize(dpy, vers, 0, vers, 1)) return "Integrated GPU" to ""
            val configAttr = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfig = IntArray(1)
            EGL14.eglChooseConfig(dpy, configAttr, 0, configs, 0, 1, numConfig, 0)
            val cfg = configs[0] ?: return "Integrated GPU" to ""
            val surf = EGL14.eglCreatePbufferSurface(
                dpy, cfg, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
            )
            val ctx = EGL14.eglCreateContext(
                dpy, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
            )
            EGL14.eglMakeCurrent(dpy, surf, surf, ctx)
            val renderer = GLES20.glGetString(GLES20.GL_RENDERER)?.trim().orEmpty()
            val vendor = GLES20.glGetString(GLES20.GL_VENDOR)?.trim().orEmpty()
            EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(dpy, surf)
            EGL14.eglDestroyContext(dpy, ctx)
            EGL14.eglTerminate(dpy)
            renderer.ifBlank { "Integrated GPU" } to vendor
        } catch (_: Exception) {
            "Integrated GPU" to ""
        }
    }

    private fun safeTrafficBytes(provider: () -> Long): Long {
        val v = runCatching(provider).getOrDefault(0L)
        return if (v == TrafficStats.UNSUPPORTED.toLong() || v < 0L) 0L else v
    }
}
