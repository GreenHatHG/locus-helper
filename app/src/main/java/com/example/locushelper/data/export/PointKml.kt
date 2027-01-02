package com.example.locushelper.data.export

import com.example.locushelper.data.media.HtmlImages
import com.example.locushelper.data.model.GeoObject.Waypoint
import com.example.locushelper.data.model.KmlSource
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.StringReader
import java.io.StringWriter
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

internal class PointPackage(val kml: String, val resources: Map<String, () -> InputStream>)

internal fun pointPackage(points: List<Waypoint>): PointPackage {
    val builder = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        isExpandEntityReferences = false
    }.newDocumentBuilder().apply {
        setEntityResolver { _, _ -> throw SAXException("External XML entities are not supported") }
    }
    val output = builder.newDocument()
    val root = output.createElementNS(KML, "kml").also(output::appendChild)
    val container = output.createElementNS(KML, "Document").also(root::appendChild)
    val resources = linkedMapOf<String, () -> InputStream>()
    val bySource = points.groupBy { it.kml?.source }
    for ((index, entry) in bySource.entries.withIndex()) {
        val (source, selected) = entry
        if (source == null) {
            for (waypoint in selected) {
                val pm = output.createElementNS(KML, "Placemark").also(container::appendChild)
                waypoint.point.name?.let { pm.field("name", it) }
                waypoint.description()?.let { pm.field("description", it) }
                waypoint.point.time?.let { pm.field("TimeStamp").field("when", it.toString()) }
                pm.field("Point").field("coordinates", with(waypoint.point) { "$lon,$lat" + (ele?.let { ",$it" } ?: "") })
            }
        } else {
            require(!DOCTYPE.containsMatchIn(source.xml)) { "KML document types are not supported" }
            val document = builder.parse(InputSource(StringReader(source.xml)))
            val sourceRoot = document.documentElement
            val prefix = if (bySource.size > 1) "source${index + 1}" else null
            val resourcePrefix = if (prefix == null) "" else "resources/$prefix/"
            val paths = source.resources.keys.filter(::safeEntry).associateWith { resourcePrefix + it }
            for ((before, after) in paths) resources[after] = { ByteArrayInputStream(source.resources.getValue(before)) }
            val wanted = selected.groupBy { it.kml!!.placemark }
            var placemark = 0
            var exported = 0
            fun visit(parent: Element) {
                for (child in parent.children()) {
                    when (child.localName) {
                        "Document", "Folder" -> visit(child)
                        "Placemark" -> {
                            val kept = wanted[++placemark].orEmpty()
                            val pointNodes = child.geometries().filter { it.localName == "Point" }
                            for ((copyIndex, waypoint) in kept.withIndex()) {
                                val copy = child.cloneNode(true) as Element
                                if (copyIndex > 0) copy.removeAttribute("id")
                                val originalPoint = pointNodes[waypoint.kml!!.point - 1]
                                copy.children().filter { it.localName in GEOMETRIES || it.localName == "MultiGeometry" }
                                    .forEach(copy::removeChild)
                                copy.appendChild(originalPoint.cloneNode(true))
                                val description = waypoint.description { resolveResource(source, paths, it) }
                                if (description != waypoint.point.desc) {
                                    val node = copy.children().first { it.localName == "description" }
                                    if ("]]>" in description.orEmpty()) node.textContent = description
                                    else {
                                        node.textContent = ""
                                        node.appendChild(document.createCDATASection(description.orEmpty()))
                                    }
                                }
                                parent.insertBefore(copy, child)
                                exported++
                            }
                            parent.removeChild(child)
                        }
                        "NetworkLink", "GroundOverlay", "ScreenOverlay", "PhotoOverlay", "Tour" -> parent.removeChild(child)
                    }
                }
            }
            visit(sourceRoot)
            check(exported == selected.size) { "Could not match all selected KML waypoints" }
            val nodes = sourceRoot.getElementsByTagNameNS("*", "*")
            for (i in 0 until nodes.length) {
                val node = nodes.item(i) as Element
                if (prefix != null) {
                    if (node.hasAttribute("id")) node.setAttribute("id", "$prefix-${node.getAttribute("id")}")
                    if (node.hasAttribute("targetId")) node.setAttribute("targetId", "$prefix-${node.getAttribute("targetId")}")
                    val schema = node.getAttribute("schemaUrl")
                    if (schema.startsWith("#")) node.setAttribute("schemaUrl", "#$prefix-${schema.drop(1)}")
                    if (node.localName == "styleUrl" && node.textContent.trim().startsWith("#")) {
                        node.textContent = "#$prefix-${node.textContent.trim().drop(1)}"
                    }
                } else if (node.localName == "styleUrl" && node.textContent.trim().startsWith("#")) {
                    node.textContent = "${prefix ?: ""}${node.textContent.trim()}"
                }
                if (node.localName == "href" || (node.localName == "Icon" && node.children().isEmpty())) {
                    resolveResource(source, paths, node.textContent.trim())?.let { node.textContent = it }
                }
            }
            for (child in sourceRoot.children()) {
                val imported = output.importNode(child, true) as Element
                for (i in 0 until sourceRoot.attributes.length) {
                    val attr = sourceRoot.attributes.item(i)
                    if (attr.namespaceURI == XMLNS && !imported.hasAttribute(attr.nodeName)) {
                        imported.setAttributeNS(XMLNS, attr.nodeName, attr.nodeValue)
                    }
                }
                container.appendChild(imported)
            }
        }
        for (image in selected.flatMap { it.downloadedImages.values }) {
            if (image.path.startsWith("files/") && safeEntry(image.path) && image.file.isFile) {
                resources[image.path] = { image.file.inputStream() }
            }
        }
    }
    val result = StringWriter()
    TransformerFactory.newInstance().newTransformer().transform(DOMSource(output), StreamResult(result))
    return PointPackage(result.toString(), resources)
}

private fun Waypoint.description(localPath: (String) -> String? = { null }): String? = point.desc?.let { html ->
    HtmlImages.rewrite(html) { downloadedImages[it]?.path ?: localPath(it) }
}

private fun resolveResource(source: KmlSource, paths: Map<String, String>, ref: String): String? {
    val origin = source.entry ?: "doc.kml"
    val relative = runCatching { URI(ref.replace(" ", "%20")) }.getOrNull() ?: return null
    if (relative.isAbsolute || relative.rawAuthority != null || relative.rawPath.isNullOrEmpty()) return null
    val base = URI(null, null, "/$origin", null)
    val target = base.resolve(relative).normalize().path.trimStart('/')
    val mapped = paths[target] ?: return null
    return URI(null, null, mapped, relative.query, relative.fragment).toASCIIString()
}

private fun safeEntry(path: String) = path.isNotBlank() && path != "doc.kml" && !path.endsWith(".kml", true) &&
    '\\' !in path && ':' !in path &&
    path.split('/').none { it.isEmpty() || it == "." || it == ".." }

private fun Element.field(name: String, value: String? = null): Element =
    ownerDocument.createElementNS(KML, name).also { appendChild(it); if (value != null) it.textContent = value }

private fun Element.children(): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
private fun Element.geometries(): List<Element> = children().flatMap {
    if (it.localName == "MultiGeometry") it.geometries() else if (it.localName in GEOMETRIES) listOf(it) else emptyList()
}

private const val KML = "http://www.opengis.net/kml/2.2"
private const val XMLNS = "http://www.w3.org/2000/xmlns/"
private val DOCTYPE = Regex("<!DOCTYPE\\s", RegexOption.IGNORE_CASE)
private val GEOMETRIES = setOf("Point", "LineString", "LinearRing", "Polygon", "Model", "Track", "MultiTrack")
