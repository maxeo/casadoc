package net.maxeo.casadoc.web.screen

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inspector.WindowInspector
import android.webkit.WebView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import org.json.JSONTokener

/**
 * Tocchi, tasti e testo del browser dentro le finestre dell'app che stanno sullo schermo [display]. Si danno alle finestre da dentro il processo:
 * nessun permesso, e niente può finire in un'altra app o sullo schermo vero. Dal thread principale.
 */
internal class ScreenInput(private val display: () -> Int, private val back: () -> Unit, /** Quanto copre la tastiera di chi guarda, in punti dal basso. */ private val keyboard: (Int) -> Unit, private val copied: (String) -> Unit) {
    private var target: View? = null
    private var down = 0L
    // dal tempo del browser a quello di qui: conta solo la distanza fra un punto e l'altro, da cui nasce la velocità del lancio
    private var shift = 0L
    private var line: Pair<View, InputConnection>? = null
    private val main = Handler(Looper.getMainLooper())

    /** Le finestre su quello schermo, dalla più in basso. */
    fun windows(): List<View> = WindowInspector.getGlobalWindowViews().filter { it.isAttachedToWindow && it.visibility == View.VISIBLE && it.display?.displayId == display() }

    private val View.flags get() = (layoutParams as? WindowManager.LayoutParams)?.flags ?: 0
    private fun View.at() = IntArray(2).also(::getLocationOnScreen)
    private fun View.holds(x: Float, y: Float) = at().let { (l, t) -> x >= l && y >= t && x < l + width && y < t + height }

    /** Quella davanti fra quelle che prendono i tasti. */
    private fun front(): View? = windows().let { all -> all.lastOrNull { it === all.first() || it.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0 } }

    private var ahead: View? = null

    /** Una finestra si è aperta o chiusa da sola: quella che adesso è davanti deve saperlo senza aspettare un tocco. */
    fun follow() {
        if (front() !== ahead) focus()
    }

    /** Android il fuoco lo dà allo schermo vero: qui lo si dice alle finestre, se no i campi non partono e il cursore non si vede. */
    fun focus() {
        val front = front()
        ahead = front
        for (v in windows()) v.dispatchWindowFocusChanged(v === front)
    }

    private fun JsonObject.number(name: String) = (this[name] as? JsonNumber)?.raw?.toDoubleOrNull()?.takeIf { it.isFinite() }
    private fun JsonObject.word(name: String) = (this[name] as? JsonText)?.value

    private var drawn: CompletableDeferred<Unit>? = null
    private var keyed = false

    /**
     * Un campo di Compose sa che cosa contiene solo dal fotogramma dopo: un tasto dato subito dopo una lettera, come succede quando la rete li porta
     * insieme, lavorerebbe sul testo di prima e la cancellerebbe. Si aspettano due fotogrammi e non un tempo: un telefono lento ci mette di più.
     */
    private suspend fun settle(key: Boolean) {
        if (key || keyed) drawn?.let { withTimeoutOrNull(1000) { it.await() } }
        keyed = key
    }

    private fun written() {
        val done = CompletableDeferred<Unit>()
        drawn = done
        Choreographer.getInstance().run { postFrameCallback { postFrameCallback { done.complete(Unit) } } }
    }

    suspend fun take(e: JsonObject) {
        when (e.word("t")) {
            "key" -> settle(true)
            "text", "compose" -> settle(false)
        }
        when (e.word("t")) {
            "touch" -> touch(e)
            "wheel" -> wheel(e)
            "key" -> key(e).also { written() }
            "text" -> typed { it.commitText(e.word("text").orEmpty().take(MAX_TEXT), 1) }.also { written() }
            "compose" -> typed { it.setComposingText(e.word("text").orEmpty().take(MAX_TEXT), 1) }.also { written() }
            "back" -> goBack()
            "keyboard" -> keyboard(e.number("h")?.toInt()?.coerceIn(0, 4000) ?: 0)
        }
    }

    private fun touch(e: JsonObject) {
        val points = (e["p"] as? JsonArray)?.items.orEmpty().mapNotNull { p -> (p as? JsonArray)?.items?.map(::value)?.takeIf { it.size == 3 } }.take(10)
        if (points.isEmpty()) return
        val at = e.number("at")?.toLong() ?: 0
        val index = (e.number("i")?.toInt() ?: 0).coerceIn(points.indices)
        val now = SystemClock.uptimeMillis()
        val kind = e.word("k")
        if (kind == "down") {
            val (_, x, y) = points[0]
            down = now
            shift = now - at
            target = null
            for (v in windows().asReversed()) {
                if (v.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0) continue
                if (v.holds(x, y) || v.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL == 0) {
                    target = v
                    break
                }
                if (v.flags and WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH != 0) send(v, MotionEvent.ACTION_OUTSIDE, now, points)
            }
        }
        val v = target ?: return
        val action = when (kind) {
            "down" -> MotionEvent.ACTION_DOWN
            "more" -> MotionEvent.ACTION_POINTER_DOWN or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            "less" -> MotionEvent.ACTION_POINTER_UP or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            "up" -> MotionEvent.ACTION_UP
            "move" -> MotionEvent.ACTION_MOVE
            else -> MotionEvent.ACTION_CANCEL
        }
        send(v, action, (at + shift).coerceIn(down, now), points)
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) target = null
    }

    private fun value(v: JsonValue) = (v as? JsonNumber)?.raw?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f

    private fun send(v: View, action: Int, time: Long, points: List<List<Float>>, source: Int = InputDevice.SOURCE_TOUCHSCREEN, scroll: Pair<Float, Float>? = null) {
        val mouse = source == InputDevice.SOURCE_MOUSE
        val properties = Array(points.size) { i ->
            MotionEvent.PointerProperties().apply {
                id = points[i][0].toInt().coerceIn(0, 31)
                toolType = if (mouse) MotionEvent.TOOL_TYPE_MOUSE else MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coordinates = Array(points.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = points[i][1]
                y = points[i][2]
                pressure = 1f
                size = 0.1f
                if (scroll != null) {
                    setAxisValue(MotionEvent.AXIS_HSCROLL, scroll.first)
                    setAxisValue(MotionEvent.AXIS_VSCROLL, scroll.second)
                }
            }
        }
        val event = MotionEvent.obtain(if (scroll == null) down else time, time, action, points.size, properties, coordinates, 0, 0, 1f, 1f, 0, 0, source, 0)
        val (l, t) = v.at()
        event.offsetLocation(-l.toFloat(), -t.toFloat())
        if (scroll == null) v.dispatchTouchEvent(event) else v.dispatchGenericMotionEvent(event)
        event.recycle()
    }

    private fun wheel(e: JsonObject) {
        val x = e.number("x")?.toFloat() ?: return
        val y = e.number("y")?.toFloat() ?: return
        val v = windows().lastOrNull { it.holds(x, y) } ?: return
        send(v, MotionEvent.ACTION_SCROLL, SystemClock.uptimeMillis(), listOf(listOf(0f, x, y)), InputDevice.SOURCE_MOUSE, (e.number("dx")?.toFloat() ?: 0f) to (e.number("dy")?.toFloat() ?: 0f))
    }

    // ---------------------------------------------------------------- scrivere

    private fun focused() = front()?.findFocus()

    /** Chi ha il fuoco sta scrivendo in un campo. */
    val editing: Boolean get() = focused()?.onCheckIsTextEditor() == true

    /**
     * Il posto della tastiera: lo stesso collegamento finché il campo è quello, come fa lei. Rifarlo a ogni lettera perde le parole a metà; uno chiuso
     * risponde di no, e allora se ne chiede un altro. Una pagina web vuole i comandi dal suo thread.
     */
    private fun typed(again: Boolean = false, block: (InputConnection) -> Boolean) {
        val v = focused()?.takeIf { it.onCheckIsTextEditor() } ?: return
        val c = line?.takeIf { it.first === v && !again }?.second ?: v.onCreateInputConnection(EditorInfo()) ?: return
        line = v to c
        val own = c.handler
        if (own != null) own.post { if (!block(c) && !again) main.post { typed(true, block) } }
        else if (!block(c) && !again) typed(true, block)
    }

    private fun key(e: JsonObject) {
        val code = KEYS[e.word("key")] ?: return
        val meta = (if ((e["ctrl"] as? JsonBool)?.value == true) KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON else 0) or
            (if ((e["shift"] as? JsonBool)?.value == true) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0)
        val page = focused() as? WebView
        // una pagina web copierebbe negli appunti del telefono
        if (page != null && meta and KeyEvent.META_CTRL_ON != 0 && (code == KeyEvent.KEYCODE_C || code == KeyEvent.KEYCODE_X)) return copy(page, code == KeyEvent.KEYCODE_X)
        front()?.let { press(it, code, meta) }
    }

    /** Chiede alla pagina quello che metterebbe negli appunti, con un evento come quello del browser: l'editor sa rispondere anche per il testo che non si vede. */
    private fun copy(page: WebView, cut: Boolean) = page.evaluateJavascript("(k=>{const d=new DataTransfer(),e=new ClipboardEvent(k,{clipboardData:d,bubbles:true,cancelable:true});" +
        "(document.activeElement||document.body).dispatchEvent(e);return d.getData('text/plain')||String(getSelection())})('${if (cut) "cut" else "copy"}')") { answer ->
        runCatching { JSONTokener(answer).nextValue() as? String }.getOrNull()?.takeIf { it.isNotEmpty() }?.let(copied)
    }

    private fun press(v: View, code: Int, meta: Int = 0) {
        val now = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) v.dispatchKeyEvent(KeyEvent(now, now, action, code, 0, meta))
    }

    private fun goBack() {
        val front = front() ?: return
        // un menu o una finestra si chiude col tasto; la schermata col suo «indietro»
        if (front === windows().first()) back() else press(front, KeyEvent.KEYCODE_BACK)
    }

    private companion object {
        const val MAX_TEXT = 20_000
        // senza «incolla»: gli appunti del telefono non sono di chi guarda, e i suoi li manda la pagina come testo
        val KEYS = mapOf("Backspace" to KeyEvent.KEYCODE_DEL, "Delete" to KeyEvent.KEYCODE_FORWARD_DEL, "Enter" to KeyEvent.KEYCODE_ENTER, "Tab" to KeyEvent.KEYCODE_TAB, "Escape" to KeyEvent.KEYCODE_ESCAPE,
            "ArrowLeft" to KeyEvent.KEYCODE_DPAD_LEFT, "ArrowRight" to KeyEvent.KEYCODE_DPAD_RIGHT, "ArrowUp" to KeyEvent.KEYCODE_DPAD_UP, "ArrowDown" to KeyEvent.KEYCODE_DPAD_DOWN,
            "Home" to KeyEvent.KEYCODE_MOVE_HOME, "End" to KeyEvent.KEYCODE_MOVE_END, "PageUp" to KeyEvent.KEYCODE_PAGE_UP, "PageDown" to KeyEvent.KEYCODE_PAGE_DOWN,
            "a" to KeyEvent.KEYCODE_A, "c" to KeyEvent.KEYCODE_C, "x" to KeyEvent.KEYCODE_X, "z" to KeyEvent.KEYCODE_Z, "y" to KeyEvent.KEYCODE_Y)
    }
}
