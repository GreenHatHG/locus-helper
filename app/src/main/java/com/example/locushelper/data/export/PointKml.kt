package com.example.locushelper.data.export

import com.example.locushelper.data.media.HtmlImages
import com.example.locushelper.data.model.GeoObject.Waypoint
import com.example.locushelper.data.model.KmlSource
import org.w3c.dom.Element
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import org.xmlpull.v1.XmlSerializer
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

internal class PointPackage(val resources: Map<String, () -> InputStream>)

internal fun pointPackage(points: List<Waypoint>, output: OutputStream): PointPackage {
    val resources = linkedMapOf<String, () -> InputStream>()
    val bySource = points.groupBy { it.kml?.source }
    val serializer = XmlPullParserFactory.newInstance().newSerializer()
    serializer.setOutput(output, "UTF-8")
    serializer.setPrefix("", KML)
    serializer.startDocument("UTF-8", null)
    serializer.startTag(KML, "kml")
    serializer.startTag(KML, "Document")
    for ((sourceIndex, entry) in bySource.entries.withIndex()) {
        val (source, selected) = entry
        if (source == null) {
            for (waypoint in selected) writeWaypoint(serializer, waypoint)
            continue
        }
        val prefix = if (bySource.size > 1) "source${sourceIndex + 1}" else null
        val paths = source.resources.keys.filter(::safeEntry).associateWith {
            (if (prefix == null) "" else "resources/$prefix/") + it
        }
        for ((before, after) in paths) resources[after] = { ByteArrayInputStream(source.resources.getValue(before)) }
        val wanted = selected.groupBy { it.kml!!.placemark }
        var placemarkIndex = 0
        var exported = 0
        var skipDepth = 0
        val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
        val sourceReader = source.file.reader()
        parser.setInput(sourceReader)
        parser.next()
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            val event = parser.eventType
            if (skipDepth > 0) {
                if (event == XmlPullParser.START_TAG) skipDepth++
                if (event == XmlPullParser.END_TAG) skipDepth--
            } else if (event == XmlPullParser.DOCDECL) {
                throw SAXException("KML document types are not supported")
            } else if (event == XmlPullParser.START_TAG && parser.name in BANNED) {
                skipDepth = 1
            } else if (event == XmlPullParser.START_TAG && parser.name == "kml") {
                for (i in 0 until parser.attributeCount) {
                    val name = parser.getAttributeName(i)
                    if (name == "xmlns" || name.startsWith("xmlns:")) {
                        serializer.setPrefix(name.substringAfter(':', ""), parser.getAttributeValue(i))
                    }
                }
            } else if (event == XmlPullParser.END_TAG && parser.depth == 1 && parser.name == "kml") {
                // Close the output wrapper after all sources have been copied.
            } else if (event == XmlPullParser.START_TAG && parser.name == "Placemark") {
                val selectedHere = wanted[++placemarkIndex].orEmpty()
                val fragment = captureSubtree(parser)
                if (selectedHere.isNotEmpty()) {
                    val (doc, placemark) = parseFeature(fragment)
                    val pointNodes = placemark.geometries().filter { it.localName == "Point" }
                    for ((copyIndex, waypoint) in selectedHere.withIndex()) {
                        val copy = placemark.cloneNode(true) as Element
                        if (copyIndex > 0) copy.removeAttribute("id")
                        val point = pointNodes[waypoint.kml!!.point - 1].cloneNode(true)
                        copy.children().filter { it.localName in GEOMETRY_NAMES || it.localName == "MultiGeometry" }
                            .forEach(copy::removeChild)
                        copy.appendChild(point)
                        waypoint.description { resolveResource(source, paths, it) }?.let { desc ->
                            val description = copy.children().firstOrNull { it.localName == "description" }
                            if (description != null && desc != waypoint.point.desc) {
                                description.textContent = ""
                                if ("]] >".replace(" ", "") in desc) description.textContent = desc
                                else description.appendChild(doc.createCDATASection(desc))
                            }
                        }
                        prefixFeature(copy, prefix, source, paths)
                        writeDom(copy, serializer)
                        exported++
                    }
                }
                parser.next()
                continue
            } else if (parser.eventType != XmlPullParser.END_DOCUMENT) {
                copyEvent(parser, serializer, prefix, source, paths)
            }
            parser.next()
        }
        sourceReader.close()
        check(exported == selected.size) { "Could not match all selected KML waypoints" }
        for (image in selected.flatMap { it.downloadedImages.values }) {
            if (image.path.startsWith("files/") && safeEntry(image.path) && image.file.isFile) {
                resources[image.path] = { image.file.inputStream() }
            }
        }
    }
    serializer.endTag(KML, "Document")
    serializer.endTag(KML, "kml")
    serializer.endDocument()
    serializer.flush()
    return PointPackage(resources)
}

private fun captureSubtree(parser: XmlPullParser): String {
    val out = java.io.StringWriter()
    val serializer = XmlPullParserFactory.newInstance().newSerializer()
    serializer.setOutput(out)
    val depth = parser.depth
    do {
        copyEvent(parser, serializer, null, null, emptyMap())
        if (parser.eventType == XmlPullParser.END_TAG && parser.depth == depth) break
        parser.next()
    } while (true)
    serializer.flush()
    return out.toString()
}

private fun copyEvent(parser: XmlPullParser, out: XmlSerializer, prefix: String?, source: KmlSource?, paths: Map<String, String>) {
    when (parser.eventType) {
        XmlPullParser.START_TAG -> {
            val ns = parser.namespace.orEmpty()
            out.startTag(ns, parser.name)
            for (i in 0 until parser.attributeCount) {
                val attrNs = parser.getAttributeNamespace(i).orEmpty()
                val name = parser.getAttributeName(i)
                var value = parser.getAttributeValue(attrNs, name)
                if (prefix != null && name == "id") value = "$prefix-$value"
                if (prefix != null && name == "targetId") value = "$prefix-$value"
                if (prefix != null && name == "schemaUrl" && value.startsWith("#")) value = "#$prefix-${value.drop(1)}"
                out.attribute(attrNs, name, value)
            }
        }
        XmlPullParser.END_TAG -> out.endTag(parser.namespace.orEmpty(), parser.name)
        XmlPullParser.TEXT, XmlPullParser.CDSECT -> {
            var text = parser.text
            if (parser.name == "styleUrl" && prefix != null && text.trim().startsWith("#")) text = "#$prefix-${text.trim().drop(1)}"
            if ((parser.name == "href" || parser.name == "Icon") && source != null) {
                resolveResource(source, paths, text.trim())?.let { text = it }
            }
            if (parser.eventType == XmlPullParser.CDSECT) out.cdsect(text) else out.text(text)
        }
        XmlPullParser.COMMENT -> out.comment(parser.text)
    }
}

private fun parseFeature(xml: String): Pair<org.w3c.dom.Document, Element> {
    val doc = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        isExpandEntityReferences = false
    }.newDocumentBuilder().apply {
        setEntityResolver { _, _ -> throw SAXException("External XML entities are not supported") }
    }.parse(InputSource(StringReader(xml)))
    return doc to doc.documentElement
}

private fun prefixFeature(element: Element, prefix: String?, source: KmlSource, paths: Map<String, String>) {
    if (prefix != null) {
        if (element.hasAttribute("id")) element.setAttribute("id", "$prefix-${element.getAttribute("id")}")
        val nodes = element.getElementsByTagNameNS("*", "*")
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as Element
            if (node.hasAttribute("id")) node.setAttribute("id", "$prefix-${node.getAttribute("id")}")
            if (node.hasAttribute("targetId")) node.setAttribute("targetId", "$prefix-${node.getAttribute("targetId")}")
            val schema = node.getAttribute("schemaUrl")
            if (schema.startsWith("#")) node.setAttribute("schemaUrl", "#$prefix-${schema.drop(1)}")
            if (node.localName == "styleUrl" && node.textContent.trim().startsWith("#")) node.textContent = "#$prefix-${node.textContent.trim().drop(1)}"
        }
    }
    val nodes = element.getElementsByTagNameNS("*", "*")
    for (i in 0 until nodes.length) {
        val node = nodes.item(i) as Element
        if (node.localName == "href" || (node.localName == "Icon" && node.children().isEmpty())) {
            resolveResource(source, paths, node.textContent.trim())?.let { node.textContent = it }
        }
    }
}

private fun writeWaypoint(out: XmlSerializer, waypoint: Waypoint) {
    out.startTag(KML, "Placemark")
    waypoint.point.name?.let { out.startTag(KML, "name"); out.text(it); out.endTag(KML, "name") }
    waypoint.description()?.let { out.startTag(KML, "description"); out.text(it); out.endTag(KML, "description") }
    out.startTag(KML, "Point"); out.startTag(KML, "coordinates")
    out.text(with(waypoint.point) { "$lon,$lat" + (ele?.let { ",$it" } ?: "") })
    out.endTag(KML, "coordinates"); out.endTag(KML, "Point"); out.endTag(KML, "Placemark")
}

private fun writeDom(node: org.w3c.dom.Node, out: XmlSerializer) {
    when (node.nodeType) {
        org.w3c.dom.Node.DOCUMENT_NODE -> for (i in 0 until node.childNodes.length) writeDom(node.childNodes.item(i), out)
        org.w3c.dom.Node.ELEMENT_NODE -> {
            val element = node as Element
            val ns = element.namespaceURI.orEmpty()
            out.startTag(ns, element.tagName.substringAfter(':'))
            for (i in 0 until element.attributes.length) {
                val attr = element.attributes.item(i)
                if (attr.nodeName == "xmlns" || attr.nodeName.startsWith("xmlns:")) out.setPrefix(attr.nodeName.substringAfter(':', ""), attr.nodeValue)
                else out.attribute(attr.namespaceURI.orEmpty(), attr.nodeName.substringAfter(':'), attr.nodeValue)
            }
            for (i in 0 until element.childNodes.length) writeDom(element.childNodes.item(i), out)
            out.endTag(ns, element.tagName.substringAfter(':'))
        }
        org.w3c.dom.Node.CDATA_SECTION_NODE -> out.cdsect(node.nodeValue ?: "")
        org.w3c.dom.Node.TEXT_NODE -> out.text(node.nodeValue ?: "")
        org.w3c.dom.Node.COMMENT_NODE -> out.comment(node.nodeValue ?: "")
    }
}

private fun Waypoint.description(localPath: (String) -> String? = { null }): String? = point.desc?.let { HtmlImages.rewrite(it) { url -> downloadedImages[url]?.path ?: localPath(url) } }
private fun resolveResource(source: KmlSource, paths: Map<String, String>, ref: String): String? {
    val origin = source.entry ?: "doc.kml"
    val relative = runCatching { URI(ref.replace(" ", "%20")) }.getOrNull() ?: return null
    if (relative.isAbsolute || relative.rawAuthority != null || relative.rawPath.isNullOrEmpty()) return null
    val target = URI(null, null, "/$origin", null).resolve(relative).normalize().path.trimStart('/')
    val mapped = paths[target] ?: return null
    return URI(null, null, mapped, relative.query, relative.fragment).toASCIIString()
}
private fun safeEntry(path: String) = path.isNotBlank() && path != "doc.kml" && !path.endsWith(".kml", true) && '\\' !in path && ':' !in path && path.split('/').none { it.isEmpty() || it == "." || it == ".." }
private fun Element.children(): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
private fun Element.geometries(): List<Element> = children().flatMap { if (it.localName == "MultiGeometry") it.geometries() else if (it.localName in GEOMETRY_NAMES) listOf(it) else emptyList() }
private const val KML = "http://www.opengis.net/kml/2.2"
private const val GEOMETRIES = "Point LineString LinearRing Polygon Model Track MultiTrack"
private val GEOMETRY_NAMES = GEOMETRIES.split(' ').toSet()
private val BANNED = setOf("NetworkLink", "GroundOverlay", "ScreenOverlay", "PhotoOverlay", "Tour")
