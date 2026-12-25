package net.maxeo.casadoc.view.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookHtmlTest {
    private val addresses = object : BookAddresses {
        override fun image(tag: Tag) = tag["src"]?.takeIf { it == "a.png" }?.let { "res/a.png" }
        override fun target(tag: Tag) = tag["href"]?.takeIf { it.startsWith("#") }?.let { Target(1, it.drop(1)) }
    }

    private fun clean(s: String) = BookHtml.clean(s, 0, addresses)

    @Test fun keepsWhatTheBookMeans() {
        assertEquals("<h2>T</h2><p>a <b>b</b> <em>c</em></p><ul><li>1</li><li>2</li></ul>", clean("<h2>T</h2><p>a <b>b</b> <em>c</em><ul><li>1<li>2</ul>"))
        assertEquals("<table><tr><td colspan=\"2\">a</td><td>b</td></tr><tr><td>c</td></tr></table>", clean("<table><tr><td colspan=2>a<td>b<tr><td>c</table>"))
        assertEquals("<p id=\"c0-x\">è – “</p>", clean("<P ID='x'>&egrave; &ndash; &#147;</P>"))
        assertEquals("<a href=\"#c1-n&quot;1\" data-part=\"1\">nota</a>", clean("<a href='#n\"1'>nota</a>"))
        assertEquals("<img src=\"res/a.png\" alt=\"x\" loading=\"lazy\">", clean("<img src=a.png alt=x>"))
    }

    @Test fun removesWhatRuns() {
        val out = clean("""<body onload="x()"><script>alert('<p>1')</script><style>p{}</style><iframe src="http://x"></iframe><p onclick="x()" style="position:fixed">ciao</p>
            <a href="javascript:x()">a</a><a href="data:text/html,x">b</a><form action="http://x"><input value=1><button>c</button></form><object data=x></object><img src=x onerror=x()><SCRIPT SRC=//x></SCRIPT><svg onload=x()><script>1</script></svg>
            <math><mtext><style><img src=x onerror=x()></style></mtext></math><base href="http://x"><meta http-equiv=refresh content="0;url=http://x"><a href="https://a.it/?a=1&amp;b=2">sito</a>""")
        for (bad in listOf("script", "alert", "onload", "onclick", "onerror", "style", "iframe", "javascript", "data:text", "form", "input", "object", "base", "meta")) assertFalse(bad + ": " + out, bad in out.lowercase())
        assertTrue(out, "<p>ciao</p>" in out && "c" in out && "<a href=\"https://a.it/?a=1&amp;b=2\">sito</a>" in out)
    }

    // il browser non deve poter leggere come elementi quello che per noi era testo
    @Test fun textStaysText() {
        assertEquals("&lt;img src=x&gt;", clean("&lt;img src=x&gt;"))
        assertEquals("&lt;b&gt;", clean("<![CDATA[<b>]]>"))
        assertEquals("1 &lt; 2", clean("1 < 2"))
    }

    @Test fun stylesBecomeClasses() {
        val out = clean("<head><title>no</title><style>@import url(x);/* .c{} */ .c, p.d { font-style:italic; text-align : center } @media print{.c{display:none}} .e{font-weight:700} div .f{color:red}</style></head><body><span class='c e'>a</span><p class=d>b</p><span class=f>c</span>")
        assertEquals("<span class=\"italic bold center\">a</span><p class=\"italic center\">b</p><span>c</span>", out)
    }

    @Test fun drawings() {
        assertEquals("<img src=\"res/a.png\" alt=\"\" loading=\"lazy\">", clean("<svg viewBox='0 0 1 1'><image xlink:href='x' src='a.png'/></svg>"))
        assertTrue(clean("<svg><path d='M0 0'/></svg>dopo").run { startsWith("<img src=\"data:image/svg+xml;base64,") && endsWith("dopo") })
        assertEquals("dopo", clean("<svg><path d='M0 0'/>dopo"))
    }

    @Test fun markupThatNeverEnds() {
        for (piece in listOf("<!--", "<a b=\"", "<div>", "<style>", "<svg>", "<![CDATA[", "<!DOCTYPE [", "<table><td>", "&#x", "<b", "</", "<math>", "<style>a{", "<style>/*")) {
            val from = System.nanoTime()
            clean(piece.repeat(200_000))
            assertTrue(piece, System.nanoTime() - from < 5_000_000_000)
        }
        clean("<")
        clean("")
    }
}
