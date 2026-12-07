package com.jichi.velanav.nav

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.roundToInt

/**
 * 步行 / 骑行双态航向角融合器：
 * - 速度 >= 2.0 m/s：直接信任高德道路吸附后的 GPS bearing（抗手机放裤兜姿态干扰）
 * - 速度 < 2.0 m/s：平滑切换至 TYPE_ROTATION_VECTOR 电子罗盘方位角（一阶低通滤波 alpha=0.25）
 */
class HeadingFusion(
    context: Context,
    private val alpha: Float = 0.25f,
    private val speedThresholdMps: Float = 2.0f
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotationSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    @Volatile
    private var filteredCompassDeg: Float = 0f
    private var hasCompassSample = false

    @Volatile
    private var currentFusedHeadingDeg: Int = 0

    private var active = false

    fun start() {
        if (active || rotationSensor == null) return
        active = true
        sensorManager.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() {
        if (!active) return
        active = false
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        SensorManager.getOrientation(rotationMatrix, orientationAngles)

        val rawDeg = ((Math.toDegrees(orientationAngles[0].toDouble()).toFloat() % 360f) + 360f) % 360f
        filteredCompassDeg = if (!hasCompassSample) {
            hasCompassSample = true
            rawDeg
        } else {
            lowPassAngle(filteredCompassDeg, rawDeg, alpha)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    /**
     * 结合当前速度与 GPS 吸附航向返回最终航向角 [0, 359]
     */
    fun fuse(speedMps: Float, gpsBearingDeg: Float): Int {
        val target = if (speedMps >= speedThresholdMps && gpsBearingDeg >= 0f) {
            ((gpsBearingDeg % 360f) + 360f) % 360f
        } else if (hasCompassSample) {
            filteredCompassDeg
        } else if (gpsBearingDeg >= 0f) {
            ((gpsBearingDeg % 360f) + 360f) % 360f
        } else {
            currentFusedHeadingDeg.toFloat()
        }
        val normalized = ((target.roundToInt() % 360) + 360) % 360
        currentFusedHeadingDeg = normalized
        return normalized
    }

    fun getCurrentHeading(): Int = currentFusedHeadingDeg

    companion object {
        /**
         * 环形角度一阶低通滤波，正确跨越 359° -> 0° 边界
         */
        fun lowPassAngle(prevDeg: Float, targetDeg: Float, alpha: Float): Float {
            var delta = (targetDeg - prevDeg + 540f) % 360f - 180f
            if (delta < -180f) delta += 360f
            val next = prevDeg + alpha * delta
            return ((next % 360f) + 360f) % 360f
        }

        fun angularDelta(aDeg: Int, bDeg: Int): Int {
            val diff = kotlin.math.abs(aDeg - bDeg) % 360
            return if (diff > 180) 360 - diff else diff
        }
    }
}
