package com.example.locushelper.data.classifier

import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject

/**
 * Groups parsed objects into per-route groups for user review (AGENTS.md §3/§5).
 *
 * Association priority: (1) KML Folder hierarchy — objects sharing a folder with a
 * line object belong together, waypoint-only folders roll up to the nearest ancestor
 * folder that has a line; (2) object structure — each GPX trk/rte is its own group,
 * since GPX wpts carry no membership; (3) name matching — a waypoint whose name
 * extends (or is extended by) a line name in the same file attaches to that line.
 * Spatial distance is deliberately not used. Everything unmatched becomes an
 * unassigned waypoint for manual assignment in the UI.
 *
 * A point is never split out of a line: trkpt/rtept stay inside their Track/Route.
 */
class Classifier {

    data class RouteGroup(
        val id: String,
        val name: String,
        val lines: List<GeoObject>,
        val points: List<GeoObject.Waypoint>,
        /** Folder path the group was built from; empty for structure/name-based groups. */
        val folderPath: List<String>,
        val sourceName: String,
    )

    data class Classification(
        val groups: List<RouteGroup>,
        val unassignedPoints: List<GeoObject.Waypoint>,
    )

    fun classify(files: List<GeoFile>): Classification {
        val groups = mutableListOf<RouteGroup>()
        val unassigned = mutableListOf<GeoObject.Waypoint>()

        for (file in files) {
            val lines = file.objects.filterIsInstance<GeoObject.Route>()
                .plus(file.objects.filterIsInstance<GeoObject.Track>())
            val waypoints = file.objects.filterIsInstance<GeoObject.Waypoint>()
            val linesByFolder = lines.groupBy { it.folderPath }
            val attached = mutableSetOf<GeoObject>()
            // Folder membership only exists in KML; GPX wpts are independent markers,
            // so an empty folderPath must not make them join the file's line groups.
            val kmlLike = !file.sourceName.endsWith(".gpx", ignoreCase = true)

            // 1+2: a folder path with ≥1 line object forms a group adopting the
            // waypoints that share exactly that path.
            for ((folder, folderLines) in linesByFolder) {
                val pts = if (kmlLike) waypoints.filter { it.folderPath == folder } else emptyList()
                groups += RouteGroup(
                    id = "${file.sourceName}#${groups.size}",
                    name = groupName(folderLines, folder, file.documentName, linesByFolder.size == 1),
                    lines = folderLines,
                    points = pts,
                    folderPath = folder,
                    sourceName = file.sourceName,
                )
                attached += folderLines
                attached += pts
            }

            // Waypoints in folders without any line: roll up to the nearest ancestor
            // folder that has one, else fall through to name matching / unassigned.
            for (wp in waypoints) {
                if (wp in attached) continue
                val ancestorFolder = linesByFolder.entries
                    .filter { (folder, _) ->
                        wp.folderPath.size > folder.size && wp.folderPath.take(folder.size) == folder
                    }
                    .maxByOrNull { it.key.size }?.key
                    ?: continue
                val idx = groups.indexOfFirst {
                    it.sourceName == file.sourceName && it.folderPath == ancestorFolder
                }
                if (idx >= 0) {
                    groups[idx] = groups[idx].copy(points = groups[idx].points + wp)
                    attached += wp
                }
            }

            // 3: name matching among what is still unattached in this file.
            for (wp in waypoints) {
                if (wp in attached) continue
                val idx = groups.indexOfFirst {
                    it.sourceName == file.sourceName && it.lines.any { line -> nameMatches(line.name, wp.name) }
                }
                if (idx >= 0) {
                    groups[idx] = groups[idx].copy(points = groups[idx].points + wp)
                    attached += wp
                }
            }
            unassigned += waypoints.filter { it !in attached }
        }
        return Classification(groups = groups, unassignedPoints = unassigned)
    }

    /**
     * Producers like 2bulu put the real title only in <Document><name> while folder and
     * line names are generic ("轨迹" / "轨迹片段1"). Generic line names are skipped so
     * the document name (one line folder in the file) or the folder name can surface.
     */
    private fun groupName(
        folderLines: List<GeoObject>,
        folder: List<String>,
        documentName: String?,
        singleLineFolder: Boolean,
    ): String =
        folderLines.singleOrNull()?.name?.takeIf { !isGenericLineName(it) }
            ?: documentName?.takeIf { singleLineFolder && it.isNotBlank() }
            ?: folder.lastOrNull()?.takeIf { it.isNotBlank() }
            ?: folderLines.first().name
            ?: "未命名路线"

    private fun isGenericLineName(name: String): Boolean =
        name.isBlank() || GENERIC_LINE_NAME.matches(name.trim())

    private fun nameMatches(lineName: String?, pointName: String?): Boolean {
        if (lineName.isNullOrBlank() || pointName.isNullOrBlank()) return false
        val line = lineName.trim()
        val point = pointName.trim()
        return point.startsWith(line) || line.startsWith(point)
    }

    private companion object {
        /** 2bulu splits one recording into "轨迹片段1", "轨迹片段2", … — not a real title. */
        val GENERIC_LINE_NAME = Regex("轨迹片段\\d*")
    }
}
