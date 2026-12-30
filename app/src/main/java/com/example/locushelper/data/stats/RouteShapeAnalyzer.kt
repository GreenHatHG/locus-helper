package com.example.locushelper.data.stats

import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.GeoPoint
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Route shape classification: loop / out-and-back / through / quasi-closed / mixed. */
enum class RouteShape { LOOP, OUT_AND_BACK, THROUGH, QUASI_CLOSED, MIXED }

data class RouteShapeResult(
    val shape: RouteShape,
    val pathLengthMeters: Double,
    val closureGapMeters: Double,
    val reverseOverlapRatio: Double,
    val isFragmented: Boolean,
)

/**
 * Pure JVM shape analyzer, layer 1 + layer 2 per new_design.md:
 * 1. closure: endpoint gap D vs adaptive threshold T = min(200, max(50, 1% of L));
 * 2. reverse overlap O: length of the path that is retraced in the opposite
 *    direction, as a share of L.
 * Segments are joined at analysis time only — the IR and exports keep them as-is.
 */
object RouteShapeAnalyzer {

    /** Resample spacing; also the grid cell size for the overlap search. */
    const val RESAMPLE_STEP_M = 10.0

    /** Closure threshold: min(200 m, max(50 m, 1% of total length)). */
    const val CLOSURE_T_MAX_M = 200.0
    const val CLOSURE_T_MIN_M = 50.0
    const val CLOSURE_T_RATIO = 0.01

    /** Two samples within this radius are "the same place". */
    const val MATCH_RADIUS_M = 10.0

    /** Headings must differ by at least this to count as opposite-direction overlap. */
    const val HEADING_OPPOSITE_DEG = 120.0

    /** Matches within this arc distance along the same path are curves, not retracing. */
    const val ADJACENT_EXCLUSION_M = 50.0

    /** A matched run must span at least this much to count (kills isolated flukes). */
    const val RUN_MIN_M = 50.0

    /** Max endpoint gap when chaining segments into one path. */
    const val SEGMENT_JOIN_GAP_M = 200.0

    const val OVERLAP_LOOP_MAX = 0.20
    const val OVERLAP_OUTBACK_MIN = 0.60

    /**
     * Quasi-closed (准闭合): gap not small enough for strict closure, but small
     * relative to the route — gap <= min(3 km, 10% of L). Never a confident loop:
     * the tentative label still comes from the overlap ratio.
     */
    const val QUASI_END_MAX_M = 3000.0
    const val QUASI_END_RATIO = 0.10

    /** User-facing label. MIXED and QUASI_CLOSED never get their own word: they show the most
     *  likely shape with a 疑似 prefix, chosen by the same overlap-nearest-threshold rule. */
    fun displayLabel(result: RouteShapeResult): String = when (result.shape) {
        RouteShape.LOOP -> "环线"
        RouteShape.OUT_AND_BACK -> "往返"
        RouteShape.QUASI_CLOSED -> tentativeLabel(result.reverseOverlapRatio)
        RouteShape.THROUGH -> "穿越"
        RouteShape.MIXED -> when {
            result.isFragmented ->
                if (result.closureGapMeters <= closureThreshold(result.pathLengthMeters)) "疑似环线"
                else "疑似穿越"
            result.closureGapMeters <= closureThreshold(result.pathLengthMeters) ->
                tentativeLabel(result.reverseOverlapRatio)
            else -> "疑似穿越"
        }
    }

    /** Mid-band overlap: lean toward the nearer threshold. The 0.4 boundary is an initial
     *  heuristic, not a calibrated standard. */
    private fun tentativeLabel(ratio: Double): String =
        if (abs(ratio - OVERLAP_LOOP_MAX) <= abs(OVERLAP_OUTBACK_MIN - ratio)) "疑似环线"
        else "疑似往返"

    fun closureThreshold(pathLengthMeters: Double): Double =
        min(CLOSURE_T_MAX_M, CLOSURE_T_MIN_M.coerceAtLeast(CLOSURE_T_RATIO * pathLengthMeters))

    /** Null when no line carries at least two points. */
    fun analyze(lines: List<GeoObject>): RouteShapeResult? {
        val segments = lines.flatMap(::segmentsOf).filter { it.size >= 2 }
        if (segments.isEmpty()) return null

        val paths = joinSegments(segments)
        val fragmented = paths.size > 1
        val lengthM = paths.sumOf { it.lengthM }
        if (lengthM <= 0.0) return null

        // Closure is judged on the longest path: for a single path that is the whole
        // route; for fragments the cross-path gap is meaningless (two loops in one
        // group would look like a through otherwise).
        val longest = paths.maxBy { it.lengthM }
        val closureGapM = longest.startPoint.distanceTo(longest.endPoint)
        val closed = closureGapM <= closureThreshold(lengthM)

        val overlapRatio = reverseOverlapRatio(paths, lengthM)
        val quasiClosed = !closed && !fragmented &&
            closureGapM <= min(QUASI_END_MAX_M, QUASI_END_RATIO * lengthM)

        // High overlap only means out-and-back when the path closes. An open path
        // that retraces itself (A->B->A->C) is a through with a repeated section,
        // UNLESS the gap is small relative to L: quasi-closed wins there (a ridge
        // route with spur round-trips plus a small endpoint gap reads as 疑似环线).
        val shape = when {
            closed && overlapRatio >= OVERLAP_OUTBACK_MIN -> RouteShape.OUT_AND_BACK
            overlapRatio >= OVERLAP_OUTBACK_MIN && fragmented -> RouteShape.OUT_AND_BACK
            quasiClosed -> RouteShape.QUASI_CLOSED
            overlapRatio >= OVERLAP_OUTBACK_MIN -> RouteShape.THROUGH
            fragmented -> RouteShape.MIXED
            closed && overlapRatio < OVERLAP_LOOP_MAX -> RouteShape.LOOP
            closed -> RouteShape.MIXED
            overlapRatio < OVERLAP_LOOP_MAX -> RouteShape.THROUGH
            else -> RouteShape.MIXED
        }
        return RouteShapeResult(
            shape = shape,
            pathLengthMeters = lengthM,
            closureGapMeters = closureGapM,
            reverseOverlapRatio = overlapRatio,
            isFragmented = fragmented,
        )
    }

    private fun segmentsOf(line: GeoObject): List<List<GeoPoint>> = when (line) {
        is GeoObject.Track -> line.segments.map { it.points }
        is GeoObject.Route -> listOf(line.points)
        is GeoObject.Waypoint -> emptyList()
    }

    /**
     * Greedy endpoint chaining: start from the first segment, repeatedly append the
     * segment whose endpoint is closest to the current path end (flipping it if the
     * end matches), within [SEGMENT_JOIN_GAP_M]. Leftovers become separate paths.
     */
    private fun joinSegments(segments: List<List<GeoPoint>>): List<Path> {
        val remaining = segments.toMutableList()
        val paths = mutableListOf<Path>()
        var current = remaining.removeAt(0)
        while (remaining.isNotEmpty()) {
            val end = current.last()
            var bestIdx = -1
            var bestReversed = false
            var bestDist = Double.MAX_VALUE
            for (i in remaining.indices) {
                val seg = remaining[i]
                val dStart = end.distanceTo(seg.first())
                val dEnd = end.distanceTo(seg.last())
                if (dStart < bestDist) {
                    bestDist = dStart; bestIdx = i; bestReversed = false
                }
                if (dEnd < bestDist) {
                    bestDist = dEnd; bestIdx = i; bestReversed = true
                }
            }
            if (bestDist > SEGMENT_JOIN_GAP_M) {
                paths += Path(current)
                current = remaining.removeAt(0)
            } else {
                val next = remaining.removeAt(bestIdx)
                current = current + (if (bestReversed) next.asReversed() else next)
            }
        }
        paths += Path(current)
        return paths
    }

    private class Path(val points: List<GeoPoint>) {
        val startPoint get() = points.first()
        val endPoint get() = points.last()
        val lengthM: Double by lazy {
            var sum = 0.0
            for (i in 1 until points.size) sum += points[i - 1].distanceTo(points[i])
            sum
        }
    }

    /** Local equirectangular meters around the first point of the first path. */
    private fun GeoPoint.distanceTo(other: GeoPoint): Double {
        val lat0 = Math.toRadians((lat + other.lat) / 2)
        val dx = (other.lon - lon) * 111320.0 * cos(lat0)
        val dy = (other.lat - lat) * 110540.0
        return sqrt(dx * dx + dy * dy)
    }

    private class Sample(val x: Double, val y: Double, val headingDeg: Double, val arcM: Double)

    private fun bearingDeg(from: GeoPoint, to: GeoPoint): Double {
        val lat0 = Math.toRadians(from.lat)
        val dLon = Math.toRadians(to.lon - from.lon)
        val dLat = Math.toRadians(to.lat - from.lat)
        val angle = atan2(dLon * cos(lat0), dLat)
        return Math.toDegrees(angle)
    }

    private fun reverseOverlapRatio(paths: List<Path>, totalLengthM: Double): Double {
        val origin = paths.first().startPoint
        val lat0Rad = Math.toRadians(origin.lat)
        fun localXY(p: GeoPoint): Pair<Double, Double> =
            (p.lon - origin.lon) * 111320.0 * cos(lat0Rad) to (p.lat - origin.lat) * 110540.0

        val allSamples = mutableListOf<MutableList<Sample>>()
        for (path in paths) {
            val samples = mutableListOf<Sample>()
            var arc = 0.0
            var nextSampleArc = 0.0
            for (i in 1 until path.points.size) {
                val a = path.points[i - 1]
                val b = path.points[i]
                val segLen = a.distanceTo(b)
                val segHeading = bearingDeg(a, b)
                val (ax, ay) = localXY(a)
                val (bx, by) = localXY(b)
                while (nextSampleArc <= arc + segLen) {
                    // Interpolate along the segment: raw points can be km apart.
                    val frac = if (segLen > 0) (nextSampleArc - arc) / segLen else 0.0
                    samples += Sample(
                        ax + (bx - ax) * frac,
                        ay + (by - ay) * frac,
                        segHeading,
                        nextSampleArc,
                    )
                    nextSampleArc += RESAMPLE_STEP_M
                }
                arc += segLen
            }
            if (samples.isEmpty() && path.points.size >= 2) {
                val (x, y) = localXY(path.points[0])
                samples += Sample(x, y, bearingDeg(path.points[0], path.points[1]), 0.0)
            }
            allSamples += samples
        }

        // Spatial hash over all samples of all paths; cell = MATCH_RADIUS_M.
        val cell = MATCH_RADIUS_M
        val grid = HashMap<Long, MutableList<Int>>()
        val flat = mutableListOf<Triple<Int, Int, Sample>>() // pathIdx, sampleIdx, sample
        fun key(ix: Int, iy: Int): Long = (ix.toLong() shl 32) or (iy.toLong() and 0xFFFFFFFFL)
        for ((p, samples) in allSamples.withIndex()) {
            for ((s, sample) in samples.withIndex()) {
                val ix = floor(sample.x / cell).toInt()
                val iy = floor(sample.y / cell).toInt()
                flat += Triple(p, s, sample)
                grid.getOrPut(key(ix, iy)) { mutableListOf() } += flat.lastIndex
            }
        }

        val matched = allSamples.map { BooleanArray(it.size) }
        for (idx in flat.indices) {
            val (p, s, sample) = flat[idx]
            val ix = floor(sample.x / cell).toInt()
            val iy = floor(sample.y / cell).toInt()
            for (dx in -1..1) {
                for (dy in -1..1) {
                    val bucket = grid[key(ix + dx, iy + dy)] ?: continue
                    for (j in bucket) {
                        if (j == idx) continue
                        val (p2, s2, other) = flat[j]
                        val ddx = sample.x - other.x
                        val ddy = sample.y - other.y
                        if (ddx * ddx + ddy * ddy > MATCH_RADIUS_M * MATCH_RADIUS_M) continue
                        if (p2 == p && abs(sample.arcM - other.arcM) <= ADJACENT_EXCLUSION_M) continue
                        if (headingDiffDeg(sample.headingDeg, other.headingDeg) < HEADING_OPPOSITE_DEG) continue
                        matched[p][s] = true
                    }
                }
            }
        }

        var matchedM = 0.0
        for (samples in matched) {
            var run = 0
            for (m in samples) {
                if (m) run++ else {
                    if (run * RESAMPLE_STEP_M >= RUN_MIN_M) matchedM += run * RESAMPLE_STEP_M
                    run = 0
                }
            }
            if (run * RESAMPLE_STEP_M >= RUN_MIN_M) matchedM += run * RESAMPLE_STEP_M
        }
        return if (totalLengthM > 0) (matchedM / totalLengthM).coerceAtMost(1.0) else 0.0
    }

    private fun headingDiffDeg(a: Double, b: Double): Double {
        var d = abs(a - b) % 360.0
        if (d > 180.0) d = 360.0 - d
        return d
    }
}
