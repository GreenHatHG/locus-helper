package com.example.locushelper.data.stats

import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.GeoPoint
import java.time.Duration
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Aggregated key figures for one route group (AGENTS.md §4). Null = no line carries the data. */
data class RouteStats(
    val distanceMeters: Double? = null,
    val durationSeconds: Long? = null,
    val elevationGainMeters: Double? = null,
    val elevationLossMeters: Double? = null,
)

/**
 * Pure JVM component deriving distance / duration / elevation figures from the IR.
 * Per line: distance and elevation accumulate over consecutive points inside each
 * segment (segments are never bridged); duration is last-minus-first timestamp per segment.
 * Group totals are sums over lines.
 */
object RouteStatsCalculator {

    /** Gain increments below this many meters are GPS noise, not real climbing. */
    const val GAIN_THRESHOLD_M = 3.0

    private const val EARTH_RADIUS_M = 6371000.0

    fun calculate(lines: List<GeoObject>): RouteStats {
        var distance = 0.0
        var duration = 0L
        var gain = 0.0
        var loss = 0.0
        var hasDistance = false
        var hasDuration = false
        var hasGain = false
        var hasLoss = false

        for (line in lines) {
            for (segment in segmentsOf(line)) {
                val segmentDistance = segmentDistance(segment)
                if (segmentDistance > 0.0) hasDistance = true
                distance += segmentDistance

                val times = segment.mapNotNull { it.time }
                if (times.size >= 2) {
                    duration += Duration.between(times.min(), times.max()).seconds
                    hasDuration = true
                }

                var segmentGain = 0.0
                var segmentLoss = 0.0
                // Hysteresis pair: valleys anchor gain, ridges anchor loss, so GPS
                // jitter below the threshold is never accumulated.
                var valley: Double? = null
                var ridge: Double? = null
                for (p in segment) {
                    val ele = p.ele ?: continue
                    val v = valley
                    val r = ridge
                    if (v == null || ele < v) {
                        valley = ele
                    } else if (ele - v >= GAIN_THRESHOLD_M) {
                        segmentGain += ele - v
                        valley = ele
                    }
                    if (r == null || ele > r) {
                        ridge = ele
                    } else if (r - ele >= GAIN_THRESHOLD_M) {
                        segmentLoss += r - ele
                        ridge = ele
                    }
                }
                if (segmentGain > 0.0) hasGain = true
                if (segmentLoss > 0.0) hasLoss = true
                gain += segmentGain
                loss += segmentLoss
            }
        }

        return RouteStats(
            distanceMeters = if (hasDistance) distance else null,
            durationSeconds = if (hasDuration) duration else null,
            elevationGainMeters = if (hasGain) gain else null,
            elevationLossMeters = if (hasLoss) loss else null,
        )
    }

    fun formatDistance(meters: Double): String =
        if (meters < 1000) "${meters.roundToInt()} m"
        else String.format("%.1f km", meters / 1000)

    fun formatDuration(seconds: Long): String {
        val totalMinutes = seconds / 60
        if (totalMinutes < 1) return "不足 1 分钟"
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return if (hours == 0L) "${minutes}分钟"
        else if (minutes == 0L) "${hours}小时"
        else "${hours}小时${minutes}分"
    }

    private fun segmentsOf(line: GeoObject): List<List<GeoPoint>> =
        when (line) {
            is GeoObject.Track -> line.segments.map { it.points }
            is GeoObject.Route -> listOf(line.points)
            is GeoObject.Waypoint -> emptyList()
        }

    private fun segmentDistance(points: List<GeoPoint>): Double {
        var sum = 0.0
        for (i in 1 until points.size) sum += haversineM(points[i - 1], points[i])
        return sum
    }

    private fun haversineM(a: GeoPoint, b: GeoPoint): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(h))
    }
}
