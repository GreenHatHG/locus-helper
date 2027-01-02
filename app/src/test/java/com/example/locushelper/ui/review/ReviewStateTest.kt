package com.example.locushelper.ui.review

import com.example.locushelper.data.classifier.Classifier
import com.example.locushelper.data.model.GeoPoint
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.TrackSegment
import com.example.locushelper.data.model.KmlPointRef
import com.example.locushelper.data.model.KmlSource
import com.example.locushelper.data.model.LocalImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewStateTest {

    private fun wp(name: String, lat: Double = 1.0) =
        GeoObject.Waypoint(GeoPoint(lat = lat, lon = 2.0, name = name))

    private fun trk(name: String) = GeoObject.Track(name, listOf(TrackSegment(emptyList())))

    // The classifier no longer produces unassigned waypoints; the pool only fills up
    // when the user removes a point from a group (excluded from export).
    private val classification = Classifier.Classification(
        groups = listOf(
            Classifier.RouteGroup(
                id = "a.kml#0", name = "北线", lines = listOf(trk("北线轨迹")),
                points = listOf(wp("起点", 1.0)), folderPath = listOf("北线"), sourceName = "a.kml",
            ),
            Classifier.RouteGroup(
                id = "a.kml#1", name = "南线", lines = listOf(trk("南线轨迹")),
                points = emptyList(), folderPath = listOf("南线"), sourceName = "a.kml",
            ),
        ),
    )

    @Test
    fun `fromClassification maps groups with empty pool`() {
        val state = ReviewState.fromClassification(classification)
        assertEquals(listOf("北线", "南线"), state.groups.map { it.name })
        assertTrue(state.groups.all { it.selected })
        assertTrue(state.unassigned.isEmpty())
        assertTrue(state.allSelected)
    }

    @Test
    fun `toggle flips one group and allSelected reacts`() {
        val state = ReviewState.fromClassification(classification).toggle("a.kml#0")
        assertEquals(listOf(false, true), state.groups.map { it.selected })
        assertFalse(state.allSelected)
        assertEquals(listOf("南线"), state.selectedGroups.map { it.name })
    }

    @Test
    fun `rename keeps group when blank`() {
        val renamed = ReviewState.fromClassification(classification)
            .rename("a.kml#0", "  新北线  ")
        assertEquals("新北线", renamed.groups[0].name)
        val kept = renamed.rename("a.kml#0", "   ")
        assertEquals("新北线", kept.groups[0].name)
    }

    @Test
    fun `unassign moves waypoint to pool and assign brings it back`() {
        val state = ReviewState.fromClassification(classification)
        val start = state.groups[0].points.single()
        val removed = state.unassign("a.kml#0", start)
        assertTrue(removed.groups[0].points.isEmpty())
        assertTrue(start in removed.unassigned)
        val back = removed.assign("a.kml#0", start)
        assertTrue(start in back.groups[0].points)
        assertTrue(back.unassigned.isEmpty())
        // Other groups untouched.
        assertEquals(0, back.groups[1].points.size)
    }

    @Test
    fun `assign ignores waypoint already in a group`() {
        val state = ReviewState.fromClassification(classification)
        val grouped = state.groups[0].points.single()
        val next = state.assign("a.kml#1", grouped)
        assertTrue(grouped !in next.groups[1].points)
    }

    @Test
    fun `toClassification drops excluded points and preserves edits`() {
        val edited = ReviewState.fromClassification(classification)
            .rename("a.kml#0", "改名组")
            .toggle("a.kml#1")
        val result = edited.toClassification()
        assertEquals("改名组", result.groups[0].name)
        assertEquals(listOf("北线轨迹"), result.groups[0].lines.map { it.name })
        assertEquals(1, result.groups[0].points.size)
        assertEquals(2, result.groups.size)

        val excluded = edited.unassign("a.kml#0", edited.groups[0].points.single())
        val withoutPoint = excluded.toClassification()
        assertEquals(0, withoutPoint.groups[0].points.size)
    }

    @Test
    fun `assign and unassign are strict no-ops on unknown ids`() {
        val state = ReviewState.fromClassification(classification)
        val start = state.groups[0].points.single()
        // Unknown group id must not delete the waypoint from its group.
        val kept = state.unassign("no-such-group", start)
        assertEquals(1, kept.groups[0].points.size)
        // Unassigning a waypoint that is not a member must not duplicate it.
        val same = state.unassign("a.kml#1", start)
        assertEquals(1, same.groups[0].points.size)
        assertTrue(start !in same.unassigned)
    }

    @Test
    fun `moving a waypoint preserves its KML source and downloaded image`() {
        val imageFile = java.io.File.createTempFile("image-", ".png").apply { writeBytes(byteArrayOf(1, 2)) }
        val image = LocalImage("files/remote.png", imageFile)
        val waypoint = wp("起点", 1.0).copy(
            kml = KmlPointRef(KmlSource(java.io.File.createTempFile("source-", ".kml").apply { writeText("<kml/>") }, "nested/doc.kml"), 1, 1),
            downloadedImages = mapOf("https://example.com/image" to image),
        )
        val groups = classification.groups.toMutableList()
        groups[0] = groups[0].copy(points = listOf(waypoint))
        val state = ReviewState.fromClassification(Classifier.Classification(groups))
        val result = state.unassign(groups[0].id, waypoint).assign(groups[1].id, waypoint).toClassification()
        assertEquals(emptyList<GeoObject.Waypoint>(), result.groups[0].points)
        assertEquals(waypoint, result.groups[1].points.single())
    }
}
