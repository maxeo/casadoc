package net.maxeo.casadoc.pdf

import android.content.res.Resources
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.LocaleList
import android.util.LruCache
import androidx.compose.ui.graphics.PathIterator
import androidx.compose.ui.graphics.PathSegment
import androidx.compose.ui.graphics.asComposePath
import net.maxeo.casadoc.l10n.Formats
import java.lang.Character.UnicodeScript
import java.util.Locale
import java.util.Optional
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Le lettere coi caratteri del telefono, qualunque sia il loro formato: Android ne dà il tracciato. */
object PhoneLetters {
    // arabo, ebraico e scritture dell'India legano le lettere fra loro: una per volta uscirebbero sbagliate
    private val SCRIPTS = setOf(UnicodeScript.HAN, UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA, UnicodeScript.HANGUL, UnicodeScript.BOPOMOFO,
        UnicodeScript.LATIN, UnicodeScript.GREEK, UnicodeScript.CYRILLIC, UnicodeScript.COMMON, UnicodeScript.INHERITED)
    private val seen by lazy { LruCache<String, Optional<Glyph>>(2000) }
    private val paint by lazy {
        Paint().apply {
            typeface = Typeface.SANS_SERIF
            textSize = 1000f
            hinting = Paint.HINTING_OFF
            isLinearText = true
        }
    }

    /** Le lingue in cui cercare gli ideogrammi: quella del testo, dell'app, e poi quelle del telefono. */
    fun locales(language: Locale?): LocaleList {
        val phone = Resources.getSystem().configuration.locales
        return LocaleList(*(listOfNotNull(language, Formats.locale) + (0 until phone.size()).map { phone[it] }).distinct().toTypedArray())
    }

    /** null se non si sa disegnare; [language] sceglie la variante degli ideogrammi, che cambia da una lingua all'altra. */
    @Synchronized fun glyph(letter: String, language: Locale?): Glyph? {
        val key = "$letter $language ${Formats.locale}"
        return (seen[key] ?: Optional.ofNullable(draw(letter, language)).also { seen.put(key, it) }).orElse(null)
    }

    private fun draw(letter: String, language: Locale?): Glyph? {
        if (letter.codePoints().anyMatch { Character.isISOControl(it) || UnicodeScript.of(it) !in SCRIPTS }) return null
        paint.textLocales = locales(language)
        if (!paint.hasGlyph(letter)) return null
        val path = Path()
        paint.getTextPath(letter, 0, letter.length, 0f, 0f, path)
        val width = paint.measureText(letter).roundToInt()
        // un'emoji è una figura: di tracciato non ha niente
        if (path.isEmpty) return if (letter.isBlank()) Glyph(width, "$width 0 0 0 0 0 d1\n") else null
        return Glyph(width, write(path, width))
    }

    private fun write(path: Path, width: Int): String {
        val out = StringBuilder()
        var left = Float.MAX_VALUE
        var bottom = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var top = -Float.MAX_VALUE
        fun put(command: Char, vararg at: Float) {
            for (i in at.indices step 2) {
                left = minOf(left, at[i])
                right = maxOf(right, at[i])
                // sullo schermo si va in giù, nel PDF in su
                bottom = minOf(bottom, -at[i + 1])
                top = maxOf(top, -at[i + 1])
                out.append(at[i].roundToInt()).append(' ').append((-at[i + 1]).roundToInt()).append(' ')
            }
            out.append(command).append('\n')
        }
        for (s in path.asComposePath().iterator(PathIterator.ConicEvaluation.AsQuadratics, 0.5f)) {
            val p = s.points
            when (s.type) {
                PathSegment.Type.Move -> put('m', p[0], p[1])
                PathSegment.Type.Line -> put('l', p[2], p[3])
                // nel PDF ci sono solo curve cubiche
                PathSegment.Type.Quadratic -> put('c', p[0] + (p[2] - p[0]) * 2 / 3, p[1] + (p[3] - p[1]) * 2 / 3, p[4] + (p[2] - p[4]) * 2 / 3, p[5] + (p[3] - p[5]) * 2 / 3, p[4], p[5])
                PathSegment.Type.Cubic -> put('c', p[2], p[3], p[4], p[5], p[6], p[7])
                PathSegment.Type.Close -> out.append("h\n")
                else -> Unit
            }
        }
        return "$width 0 ${floor(left).toInt()} ${floor(bottom).toInt()} ${ceil(right).toInt()} ${ceil(top).toInt()} d1\n${out}f\n"
    }
}
