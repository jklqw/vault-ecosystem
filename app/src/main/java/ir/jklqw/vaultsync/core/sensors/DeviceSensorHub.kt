package ir.jklqw.vaultsync.core.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.atan2
import kotlin.math.pow
import kotlin.math.sqrt

data class DeviceSensorsSnapshot(
    val azimuthDeg: Float = 0f,
    val cardinal: String = "N",
    val magneticFieldUt: Float = 0f,
    val hasCompass: Boolean = false,
    val gyroX: Float = 0f,
    val gyroY: Float = 0f,
    val gyroZ: Float = 0f,
    val pitchDeg: Float = 0f,
    val rollDeg: Float = 0f,
    val hasGyro: Boolean = false,
    val accelX: Float = 0f,
    val accelY: Float = 0f,
    val accelZ: Float = 9.81f,
    val gForce: Float = 1.0f,
    val lightLux: Float? = null,
    val pressureHpa: Float? = null,
    val altitudeMeters: Float? = null,
    val proximityCm: Float? = null,
    val availableSensorCount: Int = 0
)

/**
 * Pure Kotlin sensor mathematics (JUnit testable):
 * - Wrap-safe circular low-pass filter for compass azimuth
 * - Cardinal direction mapper (N, NE, E, SE, S, SW, W, NW)
 * - Accelerometer tilt angles (pitch / roll in degrees)
 * - Barometric pressure to altitude approximation
 */
object SensorMathLogic {

    fun normalizeDegrees(deg: Float): Float {
        var d = deg % 360f
        if (d < 0f) d += 360f
        return d
    }

    fun lowPassAzimuth(previousDeg: Float, targetDeg: Float, alpha: Float = 0.22f): Float {
        val prev = normalizeDegrees(previousDeg)
        val tgt = normalizeDegrees(targetDeg)
        var delta = tgt - prev
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        return normalizeDegrees(prev + delta * alpha.coerceIn(0.05f, 1f))
    }

    fun azimuthToCardinal(deg: Float): String {
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val idx = (((normalizeDegrees(deg) + 22.5f) / 45f).toInt()) % 8
        return dirs[idx]
    }

    fun computeMagnitude(x: Float, y: Float, z: Float): Float =
        sqrt((x * x + y * y + z * z).toDouble()).toFloat()

    fun computeTiltAngles(ax: Float, ay: Float, az: Float): Pair<Float, Float> {
        val pitchRad = atan2(ay.toDouble(), sqrt((ax * ax + az * az).toDouble()))
        val rollRad = atan2(-ax.toDouble(), az.toDouble())
        val pitchDeg = Math.toDegrees(pitchRad).toFloat().coerceIn(-90f, 90f)
        val rollDeg = Math.toDegrees(rollRad).toFloat().coerceIn(-90f, 90f)
        return pitchDeg to rollDeg
    }

    fun estimateAltitudeMeters(pressureHpa: Float, seaLevelHpa: Float = 1013.25f): Float {
        if (pressureHpa <= 0f) return 0f
        return (44330.0 * (1.0 - (pressureHpa / seaLevelHpa).toDouble().pow(0.19029495))).toFloat()
    }
}

/**
 * Lifecycle-aware hardware SensorManager hub.
 * Registers ONLY the sensors required by currently visible Overview widgets and cleanly
 * unregisters everything on `stop()` so background battery drain is zero.
 */
class DeviceSensorHub(context: Context) : SensorEventListener {

    private val sensorManager = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val _snapshot = MutableStateFlow(
        DeviceSensorsSnapshot(
            availableSensorCount = sensorManager?.getSensorList(Sensor.TYPE_ALL)?.size ?: 0
        )
    )
    val snapshot: StateFlow<DeviceSensorsSnapshot> = _snapshot.asStateFlow()

    private val gravity = FloatArray(3)
    private val geomagnetic = FloatArray(3)
    private var hasGravity = false
    private var hasGeo = false
    private val rotMatrix = FloatArray(9)
    private val orientation = FloatArray(3)
    private var lastEmitMs: Long = 0L

    fun start(
        needCompass: Boolean,
        needGyro: Boolean,
        needEnvironment: Boolean
    ) {
        stop()
        val sm = sensorManager ?: return
        val hasRotVec = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null
        val hasMag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null
        val hasGyroSensor = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null

        _snapshot.value = _snapshot.value.copy(
            hasCompass = hasRotVec || hasMag,
            hasGyro = hasGyroSensor,
            availableSensorCount = sm.getSensorList(Sensor.TYPE_ALL).size
        )

        if (needCompass) {
            sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
            }
            sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
            }
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
            }
        }

        if (needGyro) {
            sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
            }
            if (!needCompass) {
                sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                    sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
                }
            }
        }

        if (needEnvironment) {
            if (!needCompass && !needGyro) {
                sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                    sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
                }
            }
            sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
            sm.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
            sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }
    }

    fun stop() {
        runCatching { sensorManager?.unregisterListener(this) }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        val cur = _snapshot.value
        val now = System.currentTimeMillis()

        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                SensorManager.getOrientation(rotMatrix, orientation)
                val rawAzimuth = Math.toDegrees(orientation[0].toDouble()).toFloat()
                val smoothAz = SensorMathLogic.lowPassAzimuth(cur.azimuthDeg, rawAzimuth)
                val pitch = Math.toDegrees(orientation[1].toDouble()).toFloat().coerceIn(-90f, 90f)
                val roll = Math.toDegrees(orientation[2].toDouble()).toFloat().coerceIn(-90f, 90f)
                if (now - lastEmitMs >= 50L) {
                    lastEmitMs = now
                    _snapshot.value = cur.copy(
                        azimuthDeg = smoothAz,
                        cardinal = SensorMathLogic.azimuthToCardinal(smoothAz),
                        pitchDeg = pitch,
                        rollDeg = roll,
                        hasCompass = true
                    )
                }
            }

            Sensor.TYPE_MAGNETIC_FIELD -> {
                System.arraycopy(event.values, 0, geomagnetic, 0, 3)
                hasGeo = true
                val magUt = SensorMathLogic.computeMagnitude(event.values[0], event.values[1], event.values[2])
                var nextAz = cur.azimuthDeg
                if (hasGravity && SensorManager.getRotationMatrix(rotMatrix, null, gravity, geomagnetic)) {
                    SensorManager.getOrientation(rotMatrix, orientation)
                    val rawAz = Math.toDegrees(orientation[0].toDouble()).toFloat()
                    nextAz = SensorMathLogic.lowPassAzimuth(cur.azimuthDeg, rawAz)
                }
                if (now - lastEmitMs >= 60L) {
                    lastEmitMs = now
                    _snapshot.value = cur.copy(
                        azimuthDeg = nextAz,
                        cardinal = SensorMathLogic.azimuthToCardinal(nextAz),
                        magneticFieldUt = magUt,
                        hasCompass = true
                    )
                }
            }

            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, gravity, 0, 3)
                hasGravity = true
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]
                val gForce = SensorMathLogic.computeMagnitude(ax, ay, az) / SensorManager.GRAVITY_EARTH
                val (pitch, roll) = SensorMathLogic.computeTiltAngles(ax, ay, az)
                if (now - lastEmitMs >= 60L) {
                    lastEmitMs = now
                    _snapshot.value = cur.copy(
                        accelX = ax,
                        accelY = ay,
                        accelZ = az,
                        gForce = gForce,
                        pitchDeg = pitch,
                        rollDeg = roll
                    )
                }
            }

            Sensor.TYPE_GYROSCOPE -> {
                if (now - lastEmitMs >= 50L) {
                    lastEmitMs = now
                    _snapshot.value = cur.copy(
                        gyroX = event.values[0],
                        gyroY = event.values[1],
                        gyroZ = event.values[2],
                        hasGyro = true
                    )
                }
            }

            Sensor.TYPE_LIGHT -> {
                _snapshot.value = cur.copy(lightLux = event.values[0])
            }

            Sensor.TYPE_PRESSURE -> {
                val hpa = event.values[0]
                _snapshot.value = cur.copy(
                    pressureHpa = hpa,
                    altitudeMeters = SensorMathLogic.estimateAltitudeMeters(hpa)
                )
            }

            Sensor.TYPE_PROXIMITY -> {
                _snapshot.value = cur.copy(proximityCm = event.values[0])
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
