package com.example.locushelper.data.media

import java.net.URI

internal object HtmlImages {
    private val tags = Regex(
        """<!--[\s\S]*?(?:-->|$)|<([a-z][\w:-]*)(?=[\s/>])((?:[^>"']++|"[^"]*"|'[^']*')*+)>""",
        RegexOption.IGNORE_CASE,
    )
    private val attributes = Regex("""([^\s/=]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+)))?""")
    private val rawText = setOf("script", "style", "textarea", "title")
    private val entity = Regex("&(#(?:[0-9]+|[xX][0-9a-fA-F]+)|amp|quot|apos|lt|gt);")

    fun urls(html: String): List<String> = sources(html).mapNotNull { remoteUrl(it.value) }.distinct().toList()

    fun replace(html: String, paths: Map<String, String>): String = rewrite(html) { paths[it] }

    fun rewrite(html: String, resolve: (String) -> String?): String {
        val result = StringBuilder()
        var start = 0
        for (src in sources(html)) {
            val path = resolve(decode(src.value.trim())) ?: continue
            result.append(html, start, src.start).append(path)
            start = src.start + src.value.length
        }
        return result.append(html, start, html.length).toString()
    }

    private data class Source(val value: String, val start: Int)

    private fun sources(html: String): Sequence<Source> = sequence {
        var offset = 0
        while (true) {
            val tag = tags.find(html, offset) ?: break
            val name = tag.groupValues[1].lowercase()
            offset = tag.range.last + 1
            if (name in rawText) {
                val end = Regex("</$name\\s*>", RegexOption.IGNORE_CASE).find(html, offset) ?: break
                offset = end.range.last + 1
            } else if (name == "img") {
                val attrs = tag.groups[2]!!
                val src = attributes.findAll(attrs.value)
                    .firstOrNull { it.groupValues[1].equals("src", ignoreCase = true) }
                val value = src?.let { match -> (2..4).firstNotNullOfOrNull { match.groups[it] } }
                if (value != null) yield(Source(value.value, attrs.range.first + value.range.first))
            }
        }
    }

    private fun decode(value: String): String = entity.replace(value) { match ->
            when (val key = match.groupValues[1]) {
                "amp" -> "&"
                "quot" -> "\""
                "apos" -> "'"
                "lt" -> "<"
                "gt" -> ">"
                else -> {
                    val number = key.drop(1)
                    val code = if (number.startsWith('x', ignoreCase = true)) number.drop(1).toIntOrNull(16)
                    else number.toIntOrNull()
                    if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code))
                    else match.value
                }
            }
    }

    private fun remoteUrl(value: String): String? {
        val url = decode(value.trim())
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        return url.takeIf { uri.scheme.equals("http", true) || uri.scheme.equals("https", true) }
            ?.takeIf { uri.host != null && uri.userInfo == null }
    }
}
