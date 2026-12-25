package net.maxeo.casadoc.view.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PainterTest {
    private fun paint(s: String, name: String) = CodeLines(1).also { Painter(it).paint(s, Languages.of(name)!!) }.html()

    private fun has(html: String, kind: String, text: String) = assertTrue("manca <$kind> $text in $html", html.contains("<i class=\"$kind\">$text</i>"))

    @Test fun colorsEveryLanguageWithoutLosingText() {
        val code = "/* a */ #include <x> // b\n@Foo \"str \\\" ing\" 'c' `t` \$var 0x1F 3.14e-5 fun if(x) <!-- c --> <a href='x'> -- z\n\n# fine\n=begin\n\"\"\"aperta"
        val names = ("a.kt a.java a.c a.cpp a.cs a.js a.ts a.py a.html a.xml a.css a.scss a.sql a.sh a.ps1 a.php a.rb a.go a.rs a.swift a.dart a.lua a.r a.vb a.m Makefile Dockerfile a.gradle a.diff a.scad a.tex a.yaml a.toml a.ini " +
            "a.bat a.pl a.jl a.pas a.asm a.cmake a.scala a.json").split(' ')
        for (n in names) {
            assertNotNull(n, Languages.of(n))
            assertEquals(n, code, plain(paint(code, n)).removeSuffix("\n"))
        }
    }

    @Test fun kotlin() {
        val html = paint("@Test fun prova(a: String) = \"ciao\" // fine", "a.kt")
        has(html, "a", "@Test")
        has(html, "k", "fun")
        has(html, "f", "prova")
        has(html, "t", "String")
        has(html, "s", "\"ciao\"")
        has(html, "c", "// fine")
    }

    @Test fun otherLanguages() {
        has(paint("select * from t -- nota", "a.sql"), "c", "-- nota")
        has(paint("#include <a.h>", "a.c"), "a", "#include ")
        has(paint("x = a / b; y = /[/\"]+/g;", "a.js"), "s", "/[/\"]+/g")
        has(paint("fn f<'a>(x: &'a str) { 'x' }", "a.rs"), "s", "'x'")
        has(paint("#[derive(Debug)]", "a.rs"), "a", "#[derive(Debug)]")
        has(paint("nome: don't # nota", "a.yaml"), "c", "# nota")
        has(paint("nome: vale", "a.yaml"), "p", "nome")
        has(paint("[sezione]", "a.ini"), "g", "[sezione]")
        has(paint("+nuova\n-vecchia", "a.diff"), "y", "+nuova")
        has(paint("\\section{Uno} 5\\% % nota", "a.tex"), "c", "% nota")
        has(paint("Dim a ' nota", "a.vb"), "c", "' nota")
        has(paint("FROM alpine", "Dockerfile"), "k", "FROM")
        has(paint("<p class=\"x\">a</p><script>var y = 1</script><b>", "a.html"), "k", "var")
        has(paint("<b><?php echo \$x; ?></b>", "a.php"), "v", "\$x")
    }

    @Test fun commentsGoOnAcrossParts() {
        val lines = CodeLines(1)
        val state = Painter(lines).paint("a /* aperto", Languages.of("a.c"))
        has(CodeLines(2).also { Painter(it).paint("ancora */ int b", Languages.of("a.c"), state) }.html(), "c", "ancora */")
        val page = Painter(CodeLines(1)).paint("<script>var a = `uno", Languages.of("a.html"))
        has(CodeLines(2).also { Painter(it).paint("due`; let b</script><p>", Languages.of("a.html"), page) }.html(), "k", "let")
    }

    @Test(timeout = 20_000) fun hostileCodeStaysFast() {
        val names = listOf("a.js", "a.html", "a.kt", "a.sh", "a.php", "a.yaml", "a.rs", "a.ps1", "a.tex")
        for (n in names) for (s in listOf("/", "<", "\"", "'a", "/*", "<a ", "<!--", "\$" + "{", "a:", "((", "\\", "`", "@\"")) paint(s.repeat(250_000 / s.length), n)
    }
}
