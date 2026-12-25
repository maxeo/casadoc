package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.format.FileTypes

internal enum class Form { CODE, MARKUP, DIFF }

/** Le regole con cui [Painter] colora un linguaggio. */
internal class Language(
    keywords: String = "",
    val comments: List<String> = emptyList(),
    val spans: List<Span> = emptyList(),
    val form: Form = Form.CODE,
    val ignoreCase: Boolean = false,
    /** Il segno davanti a un'annotazione (`@Test`) o a una variabile (`$nome`). */
    val annotation: Char? = null,
    val variable: Char? = null,
    /** Il segno che a inizio riga comincia una direttiva (`#include`). */
    val directive: Char? = null,
    /** I segni che fanno parte delle parole, oltre a lettere, cifre e `_`. */
    val letters: String = "",
    /** Il segno che segue una chiave (`nome: valore`); con [keysFirst] solo a inizio riga. */
    val keys: Char? = null,
    val keysFirst: Boolean = true,
    /** Se una parola con la maiuscola è un tipo e una seguita da parentesi una funzione. */
    val names: Boolean = true,
    /** Commenti e stringhe cominciano solo dopo uno spazio: altrove sono testo (`don't`, `a#b`). */
    val spaced: Boolean = false,
    val sections: Boolean = false,
    val regex: Boolean = false,
) {
    val keywords: Set<String> = keywords.split(' ', '\n').filterTo(HashSet()) { it.isNotEmpty() }
    val starts: String = (comments.map { it[0] } + spans.map { it.open[0] }).toSet().joinToString("")
}

/** I linguaggi che si colorano, dal nome del file. */
internal object Languages {
    private val DOUBLE = Span("\"")
    private val SINGLE = Span("'")
    private val BACKTICK = Span("`", long = true)
    private val BLOCK = Span("/*", "*/", null, true, "c")
    private val TRIPLE = Span("\"\"\"", escape = null, long = true)
    private val SLASHES = listOf("//")
    private val HASH = listOf("#")
    private val C_SPANS = listOf(BLOCK, DOUBLE, SINGLE)

    private const val C = "auto break case const continue default do else enum extern for goto if inline register restrict return sizeof static struct switch typedef union volatile while " +
        "void char short int long float double signed unsigned bool true false NULL size_t"
    private const val CPP = "$C alignas alignof catch class concept consteval constexpr const_cast co_await co_return co_yield decltype delete dynamic_cast explicit export final friend mutable namespace new noexcept " +
        "nullptr operator override private protected public reinterpret_cast requires static_assert static_cast template this throw try typeid typename using virtual wchar_t"
    private const val JS = "abstract any as async await boolean break case catch class const constructor continue debugger declare default delete do else enum export extends false finally for from function get if implements " +
        "import in infer instanceof interface is keyof let module namespace never new null number object of override private protected public readonly return satisfies set static string super switch symbol this throw true try type typeof undefined unknown var void while with yield"
    private const val SQL = "add all alter and as asc begin between bigint blob boolean by cascade case cast char check collate column commit constraint create cross current_date current_timestamp database date datetime decimal declare default " +
        "delete desc distinct double drop else end engine escape except exec exists explain false float foreign from full function grant group having if ignore in index inner insert int integer intersect into is join key left like limit " +
        "not null numeric offset on or order outer over partition pragma primary procedure real references rename replace returning returns revoke right rollback select serial set smallint table temporary text then time timestamp tinyint to transaction trigger true " +
        "truncate union unique unsigned update use using values varchar view when where with"
    private const val BASH = "if then else elif fi for while until do done case esac in function return exit break continue local export readonly declare unset shift source set trap eval exec echo cd test true false select"

    private val c = Language(C, SLASHES, C_SPANS, directive = '#')
    private val cpp = Language(CPP, SLASHES, listOf(Span("R\"(", ")\"", null, true)) + C_SPANS, directive = '#')
    private val objective = Language("$CPP id self super nil Nil YES NO BOOL SEL IMP instancetype nonatomic strong weak copy assign readonly readwrite in", SLASHES, listOf(BLOCK, Span("@\""), DOUBLE, SINGLE), directive = '#', annotation = '@')
    private val script = Language(JS, SLASHES, C_SPANS + BACKTICK, annotation = '@', letters = "$", regex = true)
    private val css = Language("important from to and not only", emptyList(), C_SPANS, annotation = '@', letters = "-", keys = ':', keysFirst = false)
    private val lessCss = Language("important from to and not only", SLASHES, C_SPANS, annotation = '@', variable = '$', letters = "-", keys = ':', keysFirst = false)
    private val java = Language(
        "abstract assert boolean break byte case catch char class const continue default do double else enum extends false final finally float for if implements import instanceof int interface long native new non-sealed null " +
            "package permits private protected public record return sealed short static strictfp super switch synchronized this throw throws transient true try var void volatile while yield",
        SLASHES, listOf(TRIPLE) + C_SPANS, annotation = '@')
    private val kotlin = Language(
        "abstract actual annotation as break by catch class companion const constructor continue crossinline data delegate do dynamic else enum expect external false final finally for fun get if import in infix init inline inner interface " +
            "internal is it lateinit noinline null object open operator out override package private protected public reified return sealed set super suspend tailrec this throw true try typealias val var vararg when where while",
        SLASHES, listOf(TRIPLE) + C_SPANS, annotation = '@')
    private val groovy = Language("abstract as assert boolean break case catch class continue def default do double else enum extends false final finally float for if implements import in instanceof int interface long new null package private " +
        "protected public return static super switch this throw throws trait true try var void while plugins dependencies repositories implementation", SLASHES, listOf(TRIPLE, Span("'''", escape = null, long = true)) + C_SPANS, annotation = '@')
    private val scala = Language("abstract case catch class def do else enum extends extension false final finally for forSome given if implicit import inline lazy match new null object opaque override package private protected return sealed super then this throw " +
        "trait true try type using val var while with yield", SLASHES, listOf(TRIPLE) + C_SPANS, annotation = '@')
    private val csharp = Language(
        "abstract as async await base bool break byte case catch char checked class const continue decimal default delegate do double dynamic else enum event explicit extern false finally fixed float for foreach from get global goto if implicit in " +
            "init int interface internal is lock long nameof namespace new not null object operator or out override params partial private protected public readonly record ref required return sbyte sealed select set short sizeof stackalloc static string struct " +
            "switch this throw true try typeof uint ulong unchecked unsafe ushort using var virtual void volatile when where while with yield",
        SLASHES, listOf(TRIPLE, Span("@\"", "\"", null, true), Span("$@\"", "\"", null, true)) + C_SPANS, directive = '#')
    private val python = Language("and as assert async await break case class continue def del elif else except False finally for from global if import in is lambda match None nonlocal not or pass raise return self True try while with yield print len range str int float list dict set tuple",
        HASH, listOf(Span("\"\"\"", long = true), Span("'''", long = true), DOUBLE, SINGLE), annotation = '@')
    private val sql = Language(SQL, listOf("--"), listOf(BLOCK, Span("'", escape = null, long = true), Span("\"", escape = null), Span("`", escape = null)), ignoreCase = true, names = false)
    private val bash = Language(BASH, HASH, listOf(Span("\"", long = true), Span("'", escape = null, long = true)), variable = '$', letters = "-", names = false, spaced = true)
    private val power = Language("begin break catch class continue data do dynamicparam else elseif end enum exit filter finally for foreach function if in param process return switch throw trap try until using while -eq -ne -gt -lt -ge -le -like -match -and -or -not",
        HASH, listOf(Span("<#", "#>", null, true, "c"), Span("@\"", "\"@", null, true), Span("@'", "'@", null, true), Span("\"", escape = '`', long = true), Span("'", escape = null, long = true)), ignoreCase = true, variable = '$', letters = "-")
    private val batch = Language("assoc call cd choice cls copy defined del do echo else endlocal errorlevel exist exit for goto if in md mkdir move not off on pause popd pushd rd ren rmdir set setlocal shift start title type xcopy", listOf("::", "rem ", "REM "), listOf(DOUBLE), ignoreCase = true, names = false)
    val PHP = Language("abstract and array as bool break callable case catch class clone const continue declare default do echo else elseif empty enum extends false final finally float fn for foreach function global if implements include include_once instanceof int " +
        "interface isset list match mixed namespace new null or print private protected public readonly require require_once return self static string switch this throw trait true try unset use var void while yield",
        listOf("//", "#"), C_SPANS, ignoreCase = true, variable = '$')
    private val ruby = Language("alias and attr_accessor attr_reader begin break case class def defined do else elsif end ensure extend false for if in include lambda module next nil not or private proc protected public puts raise redo require require_relative rescue retry return self super then true undef unless until when while yield",
        HASH, listOf(Span("=begin", "=end", null, true, "c"), DOUBLE, SINGLE), annotation = '@', letters = "?!", spaced = true)
    private val go = Language("any bool break byte case chan complex128 const continue default defer else error fallthrough false float32 float64 for func go goto if import int int16 int32 int64 int8 interface iota make map new nil package range return rune select string struct switch true type uint uint16 uint32 uint64 uint8 var",
        SLASHES, listOf(BLOCK, DOUBLE, SINGLE, Span("`", escape = null, long = true)))
    private val rust = Language("as async await bool break char const continue crate dyn else enum extern f32 f64 false fn for i128 i16 i32 i64 i8 if impl in isize let loop match mod move mut pub ref return self Self static str struct super trait true type u128 u16 u32 u64 u8 union unsafe use usize where while",
        SLASHES, listOf(BLOCK, Span("r#\"", "\"#", null, true), Span("\"", long = true), Span("'", char = true)), directive = '#')
    private val swift = Language("actor any as associatedtype async await break case catch class continue convenience default defer deinit do else enum extension fallthrough false fileprivate final for func get guard if import in indirect init inout internal is lazy let mutating nil nonisolated open operator " +
        "optional override private protocol public repeat rethrows return self Self set some static struct subscript super switch throw throws true try typealias unowned var weak where while", SLASHES, listOf(BLOCK, TRIPLE, DOUBLE), annotation = '@', directive = '#')
    private val dart = Language("abstract as assert async await base bool break case catch class const continue covariant default deferred do double dynamic else enum export extends extension external factory false final finally for get hide if implements import in int interface is late library mixin new null num on operator part required " +
        "rethrow return sealed set show static super switch sync this throw true try typedef var void when while with yield", SLASHES, listOf(TRIPLE, Span("'''", long = true)) + C_SPANS, annotation = '@')
    private val lua = Language("and break do else elseif end false for function goto if in local nil not or repeat return self then true until while", listOf("--"), listOf(Span("--[[", "]]", null, true, "c"), Span("[[", "]]", null, true), DOUBLE, SINGLE), names = true)
    private val r = Language("break else FALSE for function if in Inf library NA NaN next NULL repeat require return TRUE while", HASH, listOf(DOUBLE, SINGLE), letters = ".")
    private val julia = Language("abstract baremodule begin break catch const continue do else elseif end export false finally for function global if import in let local macro module mutable nothing primitive quote return struct true try type using where while", HASH, listOf(Span("#=", "=#", null, true, "c"), TRIPLE, DOUBLE), annotation = '@')
    private val perl = Language("and cmp continue die do else elsif eq for foreach ge given gt if last le lt my ne next no not or our package print redo require return shift sub undef unless until use when while xor", HASH, listOf(DOUBLE, SINGLE), variable = '$', spaced = true)
    private val basic = Language("addhandler and andalso as boolean byref byte byval call case catch class const date decimal dim do double each else elseif end enum event exit false finally for friend function get handles if implements imports in inherits integer interface is isnot let long loop me module " +
        "mustinherit namespace new next not nothing object of on optional or orelse overloads overrides private property protected public raiseevent readonly redim resume return select set shared short single static step string structure sub then throw to true try until using wend when while with withevents xor",
        listOf("'"), listOf(Span("\"", escape = null)), ignoreCase = true, directive = '#')
    private val pascal = Language("and array begin boolean case char class const constructor destructor div do downto else end except false file finally for function if implementation in inherited integer interface mod nil not object of or private procedure program property public raise real record repeat set string then to true try type unit until uses var while with xor",
        SLASHES, listOf(Span("{", "}", null, true, "c"), Span("(*", "*)", null, true, "c"), Span("'", escape = null)), ignoreCase = true)
    private val assembly = Language("mov add sub mul div push pop call ret jmp je jne jz jnz cmp test and or xor not shl shr lea nop int ldr str ldp stp bl b section global extern db dw dd dq", listOf(";", "//"), listOf(BLOCK, DOUBLE, SINGLE), ignoreCase = true, letters = ".", keys = ':')
    private val make = Language("ifeq ifneq ifdef ifndef else endif include define endef export override", HASH, listOf(DOUBLE, SINGLE), variable = '$', letters = "-./%", keys = ':', names = false, spaced = true)
    private val cmake = Language("if else elseif endif foreach endforeach while endwhile function endfunction macro endmacro set include project", HASH, listOf(Span("#[[", "]]", null, true, "c"), Span("\"", long = true)), ignoreCase = true, variable = '$')
    private val docker = Language("FROM AS RUN CMD LABEL EXPOSE ENV ADD COPY ENTRYPOINT VOLUME USER WORKDIR ARG ONBUILD STOPSIGNAL HEALTHCHECK SHELL MAINTAINER", HASH, listOf(DOUBLE, SINGLE), variable = '$', letters = "-", names = false, spaced = true)
    private val scad = Language("module function if else for let each use include true false undef union difference intersection translate rotate scale mirror hull minkowski linear_extrude rotate_extrude cube sphere cylinder polyhedron square circle polygon text color echo", SLASHES, listOf(BLOCK, DOUBLE), variable = '$')
    private val latex = Language("", listOf("%"), emptyList(), variable = '\\', names = false)
    private val yaml = Language("true false null yes no on off", HASH, listOf(Span("\"", long = true), Span("'", escape = null, long = true)), letters = "-./", keys = ':', keysFirst = false, names = false, spaced = true)
    private val ini = Language("true false yes no on off", listOf("#", ";"), listOf(DOUBLE, SINGLE), letters = "-.", keys = '=', names = false, spaced = true, sections = true)
    private val toml = Language("true false inf nan", HASH, listOf(TRIPLE, Span("'''", escape = null, long = true), DOUBLE, Span("'", escape = null)), letters = "-.", keys = '=', names = false, spaced = true, sections = true)
    private val json = Language("true false null", SLASHES, listOf(BLOCK, DOUBLE, SINGLE), keys = ':', keysFirst = false, names = false)
    val MARKUP = Language(form = Form.MARKUP)
    private val diff = Language(form = Form.DIFF)

    private val byExtension = HashMap<String, Language>().apply {
        fun add(l: Language, names: String) = names.split(' ').forEach { put(it, l) }
        add(kotlin, "kt kts kotlin")
        add(java, "java")
        add(groovy, "gradle groovy")
        add(scala, "scala")
        add(c, "c h")
        add(cpp, "cpp hpp cc cxx hh ino c++")
        add(csharp, "cs csharp c#")
        add(script, "js mjs cjs ts tsx jsx javascript typescript sculta")
        add(python, "py python python3 ipython")
        add(MARKUP, "html htm xhtml xml xsd xsl xslt svg plist rss atom opml wsdl php razor cshtml vue svelte jinja j2")
        add(css, "css")
        add(lessCss, "scss sass less")
        add(sql, "sql sqlite mysql postgresql")
        add(bash, "sh bash zsh shell console")
        add(power, "ps1 powershell pwsh")
        add(batch, "bat cmd batch")
        add(ruby, "rb ruby")
        add(go, "go golang")
        add(rust, "rs rust")
        add(swift, "swift")
        add(dart, "dart")
        add(lua, "lua")
        add(r, "r")
        add(julia, "jl julia")
        add(perl, "pl perl")
        add(basic, "vb vbnet vba")
        add(pascal, "pas pascal delphi")
        add(assembly, "asm")
        add(objective, "m mm objective-c objectivec")
        add(make, "mk makefile make")
        add(cmake, "cmake")
        add(docker, "dockerfile docker")
        add(scad, "scad openscad")
        add(latex, "tex bib latex")
        add(yaml, "yaml yml")
        add(ini, "ini cfg conf config properties env editorconfig gitignore reg inf")
        add(toml, "toml")
        add(json, "json json5 jsonc jsonl ndjson webmanifest har geojson gltf")
        add(diff, "diff patch")
    }

    /** Il linguaggio di un file. */
    fun of(name: String): Language? = when (val whole = name.lowercase()) {
        "dockerfile", "makefile" -> byExtension[whole]
        "cmakelists.txt" -> cmake
        else -> byExtension[FileTypes.extensionOf(name)]
    }

    /** Il linguaggio scritto in testa a un blocco di codice Markdown. */
    fun named(name: String): Language? = byExtension[name.lowercase()]
}
