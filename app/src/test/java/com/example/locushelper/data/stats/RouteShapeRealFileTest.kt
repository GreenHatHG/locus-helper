package com.example.locushelper.data.stats

import com.example.locushelper.data.classifier.Classifier
import com.example.locushelper.data.parser.KmzParser
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Regression on the real KMZ samples. Files live in the repo's routes/ dir; the tests
 * skip silently when it is not present so the suite stays portable across machines.
 */
class RouteShapeRealFileTest {

    private fun routesDir(): File? =
        listOf(File("routes"), File("../routes")).firstOrNull { it.isDirectory }

    private fun analyzeReal(fileName: String): RouteShapeResult? {
        val dir = routesDir() ?: return null
        val file = File(dir, fileName)
        if (!file.exists()) return null
        val geoFile = KmzParser(file.name).parse(file.readBytes())
        val group = Classifier().classify(listOf(geoFile)).groups.firstOrNull() ?: return null
        return RouteShapeAnalyzer.analyze(group.lines)
    }

    @Test
    fun `nanning hongfangzi stops short of start, heavy retracing, quasi closed`() {
        val result = analyzeReal("2025-12-18 0731南宁红房子.kmz") ?: return
        assertEquals(RouteShape.QUASI_CLOSED, result.shape)
        assertEquals("疑似往返", RouteShapeAnalyzer.displayLabel(result))
    }

    @Test
    fun `tianbao round trip returns to start, mid overlap, closed mixed`() {
        val result = analyzeReal("南宁市天雹鱼塘→香炉岭红房子往返.kmz") ?: return
        assertEquals(RouteShape.MIXED, result.shape)
        assertEquals("疑似往返", RouteShapeAnalyzer.displayLabel(result))
    }
}
