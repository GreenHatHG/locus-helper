package com.example.locushelper.ui.review

import com.example.locushelper.data.classifier.Classifier
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.stats.RouteShapeAnalyzer
import com.example.locushelper.data.stats.RouteShapeResult
import com.example.locushelper.data.stats.RouteStats
import com.example.locushelper.data.stats.RouteStatsCalculator

/**
 * Pure, immutable UI state for the review screen (AGENTS.md §4). All user adjustments
 * (selection, rename, moving waypoints between groups and the excluded pool) are
 * expressed as functions returning a new state, so the whole layer stays JVM-testable.
 *
 * The classifier no longer produces unassigned waypoints; [unassigned] only holds
 * points the user explicitly removed from a group, and those are excluded from export.
 */
data class ReviewState(
    val groups: List<GroupUi> = emptyList(),
    val unassigned: List<GeoObject.Waypoint> = emptyList(),
) {
    data class GroupUi(
        val id: String,
        val name: String,
        val lines: List<GeoObject>,
        val points: List<GeoObject.Waypoint>,
        val folderPath: List<String>,
        val sourceName: String,
        val selected: Boolean = true,
        val stats: RouteStats = RouteStats(),
        val shape: RouteShapeResult? = null,
        /** KMZ passthrough state for the point export; without it a KMZ source
         *  degrades to a plain GPX point file (see [toClassification]). */
        val rawKml: ByteArray? = null,
        val attachments: Map<String, ByteArray> = emptyMap(),
        /** Remote media links of the source file (photos that are URLs only). */
        val remoteMediaUrls: List<String> = emptyList(),
    ) {
        val lineCount: Int get() = lines.size

        /** True when the source file carries no local images/videos, only remote links. */
        val hasRemoteOnlyWarning: Boolean get() = remoteMediaUrls.isNotEmpty()
    }

    val selectedGroups: List<GroupUi> get() = groups.filter { it.selected }
    val allSelected: Boolean get() = groups.isNotEmpty() && groups.all { it.selected }

    companion object {
        fun fromClassification(
            classification: Classifier.Classification,
        ): ReviewState = ReviewState(
            groups = classification.groups.map {
                GroupUi(
                    id = it.id,
                    name = it.name,
                    lines = it.lines,
                    points = it.points,
                    folderPath = it.folderPath,
                    sourceName = it.sourceName,
                    stats = RouteStatsCalculator.calculate(it.lines),
                    shape = RouteShapeAnalyzer.analyze(it.lines),
                    rawKml = it.rawKml,
                    attachments = it.attachments,
                    remoteMediaUrls = it.remoteMediaUrls,
                )
            },
        )
    }

    fun toggle(groupId: String): ReviewState = copy(
        groups = groups.map { if (it.id == groupId) it.copy(selected = !it.selected) else it },
    )

    fun selectAll(): ReviewState = copy(groups = groups.map { it.copy(selected = true) })

    fun deselectAll(): ReviewState = copy(groups = groups.map { it.copy(selected = false) })

    fun rename(groupId: String, name: String): ReviewState = copy(
        groups = groups.map {
            if (it.id == groupId) it.copy(name = name.trim().ifEmpty { it.name }) else it
        },
    )

    /** Moves a waypoint from the unassigned pool into a group; no-op unless the
     *  waypoint is unassigned AND the target group exists. */
    fun assign(groupId: String, waypoint: GeoObject.Waypoint): ReviewState {
        if (waypoint !in unassigned || groups.none { it.id == groupId }) return this
        return copy(
            groups = groups.map {
                if (it.id == groupId && waypoint !in it.points) {
                    it.copy(points = it.points + waypoint)
                } else {
                    it
                }
            },
            unassigned = unassigned - waypoint,
        )
    }

    /** Moves a waypoint from a group back to the unassigned pool; no-op when the
     *  waypoint is not a member of the group (prevents phantom duplicates). */
    fun unassign(groupId: String, waypoint: GeoObject.Waypoint): ReviewState {
        val group = groups.firstOrNull { it.id == groupId } ?: return this
        if (waypoint !in group.points) return this
        return copy(
            groups = groups.map {
                if (it.id == groupId) it.copy(points = it.points - waypoint) else it
            },
            unassigned = if (waypoint !in unassigned) unassigned + waypoint else unassigned,
        )
    }

    /** Projects the edited state back into the classifier model for export; points in
     *  [unassigned] are deliberately dropped (user excluded them). */
    fun toClassification(): Classifier.Classification = Classifier.Classification(
        groups = groups.map {
            Classifier.RouteGroup(
                id = it.id,
                name = it.name,
                lines = it.lines,
                points = it.points,
                folderPath = it.folderPath,
                sourceName = it.sourceName,
                attachments = it.attachments,
                rawKml = it.rawKml,
                remoteMediaUrls = it.remoteMediaUrls,
            )
        },
    )
}
