package com.playhm.android.core.reader

import java.net.URI
import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Reader mode HTML sanitizer & allowlisted AST extractor
 * (1:1 parity with `next-play-hm/src/lib/reader/sanitize.ts`).
 *
 * Strips active/executable tags (`script`, `style`, `iframe`, `svg`, `form`, etc.),
 * locates the primary article container (`article`, `#js_content`, `#content`, `.article-content`, or `body`),
 * verifies minimum text threshold (200 chars), caps tree depth (25) and node count (4000),
 * and absolutizes `img` (`src` / `data-src`) and `a` (`href`) to strict `http(s)` URLs.
 */
@Serializable
data class ReaderNode(
    val tag: String,
    val text: String? = null,
    val attrs: Map<String, String>? = null,
    val children: List<ReaderNode>? = null,
)

object ReaderSanitizer {
    const val TEXT_TAG = "#text"
    const val MAX_NODES = 4_000
    const val MAX_DEPTH = 25
    const val MIN_CONTENT_CHARS = 200

    val ALLOWED_TAGS: Set<String> = setOf(
        "p",
        "h1",
        "h2",
        "h3",
        "h4",
        "h5",
        "h6",
        "ul",
        "ol",
        "li",
        "blockquote",
        "pre",
        "code",
        "strong",
        "b",
        "em",
        "i",
        "u",
        "s",
        "del",
        "a",
        "img",
        "br",
        "hr",
        "table",
        "thead",
        "tbody",
        "tr",
        "th",
        "td",
        "figure",
        "figcaption",
        "span",
        "div",
        "section",
        "article",
    )

    private const val DROP_SELECTOR =
        "script,style,noscript,template,iframe,svg,link,meta,form,input,button,select,textarea,audio,video,object,embed"

    private class NodeCounter(var count: Int = 0)

    fun extractFromHtml(html: String, baseUrl: String): List<ReaderNode>? {
        val doc = Jsoup.parse(html, baseUrl)
        return extractReaderNodes(doc, baseUrl)
    }

    fun extractReaderNodes(doc: Document, baseUrl: String): List<ReaderNode>? {
        doc.select(DROP_SELECTOR).remove()

        val root: Element = doc.selectFirst("article")
            ?: doc.getElementById("js_content")
            ?: doc.selectFirst("#content")
            ?: doc.selectFirst(".article-content")
            ?: doc.body()
            ?: return null

        if (root.text().trim().length < MIN_CONTENT_CHARS) {
            return null
        }

        val counter = NodeCounter()
        val nodes = ArrayList<ReaderNode>()
        for (child in root.childNodes()) {
            val converted = convertNode(child, baseUrl, 0, counter) ?: continue
            nodes.add(converted)
            if (counter.count > MAX_NODES) break
        }
        return nodes.takeIf { it.isNotEmpty() }
    }

    fun absolutizeHttpUrl(rawUrl: String, baseUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        return try {
            val resolved = URI(baseUrl).resolve(trimmed)
            val scheme = resolved.scheme?.lowercase() ?: return null
            if (scheme == "http" || scheme == "https") resolved.toASCIIString() else null
        } catch (_: Exception) {
            null
        }
    }

    private fun convertNode(
        node: Node,
        baseUrl: String,
        depth: Int,
        counter: NodeCounter,
    ): ReaderNode? {
        if (depth > MAX_DEPTH || counter.count > MAX_NODES) return null

        if (node is TextNode) {
            val text = node.wholeText
            if (text.isBlank()) return null
            counter.count += 1
            return ReaderNode(tag = TEXT_TAG, text = text)
        }

        if (node !is Element) return null

        val tag = node.tagName().lowercase()
        if (tag !in ALLOWED_TAGS) return null
        counter.count += 1

        if (tag == "br" || tag == "hr") {
            return ReaderNode(tag = tag)
        }

        if (tag == "img") {
            val rawSrc = node.attr("src").ifBlank { node.attr("data-src") }
            val src = absolutizeHttpUrl(rawSrc, baseUrl) ?: return null
            return ReaderNode(
                tag = tag,
                attrs = mapOf(
                    "src" to src,
                    "alt" to node.attr("alt"),
                ),
            )
        }

        if (tag == "a") {
            val href = absolutizeHttpUrl(node.attr("href"), baseUrl)
            val children = convertChildren(node, baseUrl, depth, counter)
            return ReaderNode(
                tag = tag,
                attrs = href?.let { mapOf("href" to it) },
                children = children,
            )
        }

        val children = convertChildren(node, baseUrl, depth, counter)
        return ReaderNode(
            tag = tag,
            children = children,
        )
    }

    private fun convertChildren(
        element: Element,
        baseUrl: String,
        depth: Int,
        counter: NodeCounter,
    ): List<ReaderNode> {
        val list = ArrayList<ReaderNode>()
        for (child in element.childNodes()) {
            val converted = convertNode(child, baseUrl, depth + 1, counter) ?: continue
            list.add(converted)
            if (counter.count > MAX_NODES) break
        }
        return list
    }
}
