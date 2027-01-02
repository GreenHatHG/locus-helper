package com.example.locushelper.data.media

import org.junit.Assert.assertEquals
import org.junit.Test

class HtmlImagesTest {
    @Test
    fun `only remote image sources are collected with query and duplicates preserved once`() {
        val html = """<a href="https://example.com/page"><img src="https://cdn.example/photo?id=2&amp;size=large" /></a>
            <img src='https://cdn.example/photo?id=2&amp;size=large'>"""

        assertEquals(listOf("https://cdn.example/photo?id=2&size=large"), HtmlImages.urls(html))
    }

    @Test
    fun `website and style icon links are not media`() {
        val html = """<a href="https://example.com/page">link</a>
            <link rel="icon" href="https://cdn.example/icon.png">
            <img src="files/local.jpg">"""

        assertEquals(emptyList<String>(), HtmlImages.urls(html))
    }

    @Test
    fun `replaces downloaded image src and leaves surrounding markup`() {
        val html = """<div><a href=""><img src="https://cdn.example/a.jpg?x=1&amp;y=2"></a></div>"""

        assertEquals(
            """<div><a href=""><img src="files/a.jpg"></a></div>""",
            HtmlImages.replace(html, mapOf("https://cdn.example/a.jpg?x=1&y=2" to "files/a.jpg")),
        )
    }
}
