package com.example.locushelper.ui.review

import com.example.locushelper.data.classifier.Classifier
import com.example.locushelper.data.model.GeoPoint
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.TrackSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewStateTest {

    private fun wp(name: String, lat: Double = 1.0) =
        GeoObject.Waypoint(GeoPoint(lat = lat, lon = 2.0, name = name))

    private fun trk(name: String) = GeoObject.Track(name, listOf(TrackSegment(emptyList())))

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
        unassignedPoints = listOf(wp("孤点", 9.0)),
    )

    @Test
    fun `fromClassification maps groups and unassigned`() {
        val state = ReviewState.fromClassification(classification)
        assertEquals(listOf("北线", "南线"), state.groups.map { it.name })
        assertTrue(state.groups.all { it.selected })
        assertEquals(listOf("孤点"), state.unassigned.map { it.name })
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
    fun `assign moves waypoint from unassigned into group`() {
        val state = ReviewState.fromClassification(classification)
        val lonely = state.unassigned.single()
        val next = state.assign("a.kml#1", lonely)
        assertTrue(lonely in next.groups[1].points)
        assertTrue(next.unassigned.isEmpty())
        // Other groups untouched: 北线 keeps its original 起点 point.
        assertEquals(1, next.groups[0].points.size)
    }

    @Test
    fun `assign ignores waypoint already in a group`() {
        val state = ReviewState.fromClassification(classification)
        val grouped = state.groups[0].points.single()
        val next = state.assign("a.kml#1", grouped)
        assertTrue(grouped !in next.groups[1].points)
    }

    @Test
    fun `unassign moves waypoint back and assign round trips`() {
        val state = ReviewState.fromClassification(classification)
        val start = state.groups[0].points.single()
        val removed = state.unassign("a.kml#0", start)
        assertTrue(removed.groups[0].points.isEmpty())
        assertTrue(start in removed.unassigned)
        val back = removed.assign("a.kml#0", start)
        assertTrue(start in back.groups[0].points)
        assertTrue(start !in back.unassigned)
    }

    @Test
    fun `toClassification preserves edits`() {
        val edited = ReviewState.fromClassification(classification)
            .rename("a.kml#0", "改名组")
            .toggle("a.kml#1")
        val result = edited.assign("a.kml#0", edited.unassigned.single()).toClassification()
        assertEquals("改名组", result.groups[0].name)
        assertEquals(listOf("北线轨迹"), result.groups[0].lines.map { it.name })
        assertEquals(2, result.groups[0].points.size)
        assertEquals(2, result.groups.size)
        assertTrue(result.unassignedPoints.isEmpty())
    }

    @Test
    fun `assign and unassign are strict no-ops on unknown ids`() {
        val state = ReviewState.fromClassification(classification)
        val lonely = state.unassigned.single()
        val start = state.groups[0].points.single()
        // Unknown group id must not delete the waypoint from the pool.
        val kept = state.assign("no-such-group", lonely)
        assertTrue(lonely in kept.unassigned)
        // Unassigning a waypoint that is not a member must not duplicate it.
        val same = state.unassign("a.kml#1", start)
        assertEquals(1, same.groups[0].points.size)
        assertTrue(start !in same.unassigned)
        // The pool is untouched (still holds the original lonely waypoint).
        assertTrue(lonely in same.unassigned)
    }
}
