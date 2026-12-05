package com.playhm.android.core.reader

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderSanitizerTest {

    @Test
    fun `extractFromHtml strips scripts event handlers and javascript links while keeping article AST`() {
        val bodyParagraph = "Kotlin Coroutines provide structured concurrency for large-scale Android apps. ".repeat(5)
        val html = """
            <html>
              <head><title>Coroutines Guide</title></head>
              <body>
                <nav>Top navigation noise</nav>
                <article>
                  <h1>Structured Concurrency</h1>
                  <script>window.stealCookies()</script>
                  <p onclick="evil()">$bodyParagraph</p>
                  <p><a href="javascript:alert(1)">BadLink</a> and <a href="/blog/show/99">RelativeLink</a></p>
                  <pre><code>suspend fun fetch() = coroutineScope { }</code></pre>
                </article>
              </body>
            </html>
        """.trimIndent()

        val nodes = ReaderSanitizer.extractFromHtml(html, "https://www.wanandroid.com/index")
        assertNotNull(nodes)
        val serialized = nodes.toString()
        assertTrue(serialized.contains("Structured Concurrency"))
        assertTrue(!serialized.contains("stealCookies"))
        assertTrue(!serialized.contains("javascript:"))
        assertTrue(serialized.contains("https://www.wanandroid.com/blog/show/99"))
    }

    @Test
    fun `extractFromHtml returns null when extracted text is shorter than 200 chars`() {
        val shortHtml = "<html><body><article><p>Too short.</p></article></body></html>"
        assertNull(ReaderSanitizer.extractFromHtml(shortHtml, "https://www.wanandroid.com"))
    }
}
