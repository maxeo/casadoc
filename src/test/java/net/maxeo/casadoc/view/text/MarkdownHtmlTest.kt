package net.maxeo.casadoc.view.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownHtmlTest {
    private fun html(s: String) = MarkdownHtml(s).html().removePrefix("<article class=\"markdown\">").removeSuffix("</article>")

    @Test fun blocks() {
        assertEquals("<h1 id=\"md-titolo-uno\">Titolo <em>uno</em></h1><p>testo\nancora</p><hr>", html("# Titolo *uno* #\ntesto\nancora\n\n---"))
        assertEquals("<h2 id=\"md-sotto\">Sotto</h2>", html("Sotto\n---"))
        assertEquals("<blockquote><p>a\nb</p></blockquote>", html("> a\n> b"))
        assertTrue(html("```kotlin\nval a = 1\n```").contains("<i class=\"k\">val</i>"))
        assertTrue(html("```\naperto\n<b>").contains("&lt;b&gt;"))
        assertTrue(html("---\ntitolo: x\n---\n# A").contains("<i class=\"p\">titolo</i>"))
    }

    @Test fun lists() {
        assertEquals("<ul><li><p>a</p><ul><li><p>b</p></li></ul></li><li><p>c</p></li></ul>", html("- a\n  - b\n- c"))
        assertEquals("<ol start=\"3\"><li><p>a</p></li><li><p>b</p></li></ol>", html("3. a\n\n4. b"))
        assertEquals("<ul><li class=\"task\"><input type=\"checkbox\" disabled checked><p>fatto</p></li><li class=\"task\"><input type=\"checkbox\" disabled><p>no</p></li></ul>", html("- [x] fatto\n- [ ] no"))
        assertEquals("<ul><li><p>a</p></li></ul><p>fuori</p>", html("- a\n\nfuori"))
        assertEquals("<ul><li><p>a</p><p>dentro</p></li></ul>", html("- a\n\n  dentro"))
    }

    @Test fun tables() {
        assertEquals("<div class=\"wide\"><table><tr><th>a</th><th align=\"right\">b</th></tr><tr><td>1|2</td><td align=\"right\"><code>x|y</code></td></tr></table></div><p>dopo</p>", html("| a | b |\n|---|--:|\n| 1\\|2 | `x|y` |\n\ndopo"))
    }

    @Test fun inline() {
        assertEquals("<p><strong>a</strong> <em>b</em> <del>c</del> snake_case_name 2 * 3 * 4</p>", html("**a** _b_ ~~c~~ snake_case_name 2 * 3 * 4"))
        assertEquals("<p><strong><em>x</em></strong> *y* <code>&lt;b&gt;</code><br>z</p>", html("***x*** \\*y\\* `<b>`  \nz"))
        assertEquals("<p><a href=\"https://x.it/a_(b)\">t</a> <a href=\"https://y.it\">https://y.it</a>.</p>", html("[t](https://x.it/a_(b) \"titolo\") https://y.it."))
        assertEquals("<p><a href=\"https://x.it\">Nome</a></p>", html("[Nome]\n\n[nome]: https://x.it"))
        assertEquals("<p><span class=\"alt\">un gatto</span></p>", html("![un gatto](https://x.it/g.png)"))
        assertEquals("<p><a href=\"#md-uno\">su</a></p>", html("[su](#uno)"))
    }

    @Test fun hostile() {
        val html = html("[x](javascript:alert(1)) <script>alert(1)</script> <b onclick=x>y</b> <img src=x onerror=y alt='z'>\n\n<iframe src=x></iframe>\n\n<https://x.it/\"onx=\"y>")
        assertFalse(html, Regex("<script|javascript:|<iframe|<img|<b onclick|href=\"[^\"]*\"onx").containsMatchIn(html))
    }

    @Test(timeout = 20_000) fun hostileTextStaysFast() {
        for (s in listOf("*a ", "[", "![", "`", "<", "_a", "> ", "- ", "**", "&", "<!--", "[a](", "~~x", "1. ", "|", "\n<!--", "\n> - ", "  ")) html(s.repeat(300_000 / s.length))
        html((0 until 2000).joinToString("\n") { " ".repeat(it) + "- a" })
    }
}
