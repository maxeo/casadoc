package net.maxeo.casadoc.smoke

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.PersistableBundle
import android.os.SystemClock
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.annotation.StringRes
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.Hyphens
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import java.io.File
import kotlin.math.abs

/**
 * L'app come la usa una persona: si trova quello che c'è scritto nell'albero di accessibilità e si preme con tocchi veri, che un elemento
 * coperto o fuori dallo schermo non riceve. Si aspetta sempre che qualcosa succeda, mai un tempo fisso.
 */
internal class Screen {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val app = instrumentation.targetContext.applicationContext as CasadocApp
    private val automation = instrumentation.uiAutomation

    /** L'app davanti; dopo una rotazione può essere un'altra. */
    val activity: MainActivity? get() {
        var found: Activity? = null
        instrumentation.runOnMainSync { found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull { it is MainActivity } }
        return found as MainActivity?
    }

    /** Un testo dell'app, nella lingua in cui la si sta guardando. */
    fun text(@StringRes id: Int, vararg args: Any): String = (activity ?: app).getString(id, *args)

    fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText() }.trim()

    // ---------------------------------------------------------------- aprire e chiudere

    /** Come toccando l'icona: se è già aperta torna davanti com'era. */
    fun launch(): MainActivity {
        app.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClass(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        return wait("l'app davanti") { activity.takeIf { root() != null } }
    }

    fun close() {
        val open = ArrayList<Activity>()
        instrumentation.runOnMainSync {
            for (s in Stage.entries) if (s != Stage.DESTROYED) open += ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(s)
            open.forEach { it.finishAndRemoveTask() }
        }
        wait("l'app chiusa") { true.takeIf { open.all { it.isDestroyed } } }
    }

    fun back() = global(AccessibilityService.GLOBAL_ACTION_BACK)

    fun home() = global(AccessibilityService.GLOBAL_ACTION_HOME)

    private fun global(action: Int) { check(automation.performGlobalAction(action)) }

    // ---------------------------------------------------------------- guardare

    /** Quello che si vede, della finestra davanti e solo se è dell'app. */
    private fun root(): AccessibilityNodeInfo? {
        // la copia tenuta da UiAutomation può restare indietro; prima di Android 14 la svuota riscrivere le impostazioni del servizio
        if (Build.VERSION.SDK_INT >= 34) automation.clearCache() else automation.serviceInfo = automation.serviceInfo
        return automation.rootInActiveWindow?.takeIf { it.packageName == app.packageName }
    }

    private fun nodes(from: AccessibilityNodeInfo? = root()): Sequence<AccessibilityNodeInfo> = sequence {
        if (from == null) return@sequence
        yield(from)
        for (i in 0 until from.childCount) yieldAll(nodes(from.getChild(i)))
    }

    private fun AccessibilityNodeInfo.says(wanted: String) = contentDescription?.toString() == wanted || text?.toString() == wanted
    private fun AccessibilityNodeInfo.box() = Rect().also(::getBoundsInScreen)
    private val AccessibilityNodeInfo.shown get() = isVisibleToUser && box().let { it.width() > 0 && it.height() > 0 }

    fun seen(wanted: String): AccessibilityNodeInfo? = nodes().firstOrNull { it.shown && it.says(wanted) }

    /** Un elemento la cui scritta comincia con [start]: il resto è un numero che non si sa. */
    fun starting(start: String): AccessibilityNodeInfo? = nodes().firstOrNull { it.shown && it.text?.startsWith(start) == true }

    /** Quello che si vede con [part] dentro la scritta. */
    fun holding(part: String): AccessibilityNodeInfo? = nodes().firstOrNull { it.shown && it.text?.contains(part) == true }

    /** [part] in mezzo a un testo più lungo, anche dentro una pagina web. */
    fun contains(part: String) = nodes().any { it.shown && (it.text?.contains(part) == true || it.contentDescription?.contains(part) == true) }

    fun <T : Any> wait(what: String, seconds: Int = 40, get: () -> T?): T {
        val end = SystemClock.elapsedRealtime() + seconds * 1000
        while (true) {
            get()?.let { return it }
            if (SystemClock.elapsedRealtime() > end) break
            SystemClock.sleep(50)
        }
        throw AssertionError("non arriva: $what. ${report()}")
    }

    /** Che cosa si vede quando una prova cade; la schermata resta fra i file dell'app, da dove tools/device-tests la prende. */
    fun report(): String {
        val test = Thread.currentThread().stackTrace.lastOrNull { it.className.startsWith(javaClass.`package`!!.name) && it.className.endsWith("Test") }
        runCatching {
            val folder = File(app.getExternalFilesDir(null), "shots").apply { mkdirs() }
            File(folder, "${test?.className?.substringAfterLast('.')}-${test?.methodName}.png").outputStream().use { picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val window = automation.rootInActiveWindow?.packageName
        return "Davanti c'è $window, si vede: ${nodes().filter { it.shown }.mapNotNull { it.text ?: it.contentDescription }.filter { it.isNotBlank() }.map { it.take(60) }.take(40).toList()}"
    }

    fun find(@StringRes id: Int): AccessibilityNodeInfo = find(text(id))
    fun find(wanted: String): AccessibilityNodeInfo = wait("«$wanted»") { seen(wanted) }
    fun gone(wanted: String) { wait("che «$wanted» sparisca") { true.takeIf { root() != null && seen(wanted) == null } } }

    /** Porta in vista un elemento scorrendo, prima in giù e poi in su. */
    fun reach(wanted: String): AccessibilityNodeInfo {
        wait("una schermata") { root() }
        var down = true
        var turns = 0
        return wait("«$wanted», anche scorrendo") {
            seen(wanted) ?: run {
                val action = if (down) AccessibilityAction.ACTION_SCROLL_DOWN else AccessibilityAction.ACTION_SCROLL_UP
                val list = nodes().filter { it.shown && action in it.actionList }.maxByOrNull { it.box().run { width() * height() } }
                // in fondo si torna indietro: l'elenco può essersi riempito dopo
                if (list?.performAction(action.id) != true && turns++ % 4 == 3) down = !down
                null
            }
        }
    }

    // ---------------------------------------------------------------- toccare e scrivere

    fun press(@StringRes id: Int) = press(text(id))

    /** Preme dove si trova, quando ha smesso di muoversi; se serve scorre. */
    fun press(wanted: String, long: Boolean = false) {
        reach(wanted)
        still(wanted, long) { seen(wanted) }
    }

    fun press(what: String, get: () -> AccessibilityNodeInfo?) = still(what, false, get)

    private fun still(what: String, long: Boolean, get: () -> AccessibilityNodeInfo?) {
        var before: Rect? = null
        var since = 0L
        val at = wait("«$what» fermo") {
            val now = get()?.box()
            if (now != before) since = SystemClock.elapsedRealtime()
            before = now
            // su un telefono lento lo scorrimento sembra fermo fra un fotogramma e l'altro, e toccando lo si fermerebbe soltanto
            now?.takeIf { SystemClock.elapsedRealtime() - since > 300 }
        }
        touch(at.exactCenterX(), at.exactCenterY(), long)
    }

    private fun touch(x: Float, y: Float, long: Boolean) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, at: Long) {
            val event = MotionEvent.obtain(down, at, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            check(automation.injectInputEvent(event, true)) { "il tocco non arriva" }
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, down)
        // un tocco lungo è lungo per definizione: è l'unico tempo che conta davvero
        SystemClock.sleep(if (long) 900 else 40)
        send(MotionEvent.ACTION_UP, SystemClock.uptimeMillis())
    }

    /** Due tocchi di fila in mezzo a [wanted]. */
    fun doubleTap(wanted: String) {
        val at = find(wanted).box()
        touch(at.exactCenterX(), at.exactCenterY(), false)
        SystemClock.sleep(80)
        touch(at.exactCenterX(), at.exactCenterY(), false)
    }

    /** Mette [value] nella casella che si vede. */
    fun write(value: String) {
        wait("la casella dove scrivere") {
            nodes().firstOrNull { it.shown && it.isEditable }?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) })?.takeIf { it }
        }
        wait("«$value» nella casella") { nodes().firstOrNull { it.isEditable && it.text?.toString() == value } }
    }

    /** Incolla dove c'è il cursore, nell'editor che è una pagina web. Coi tasti ci si metterebbe di mezzo la tastiera della lingua: in giapponese diventano kana. */
    fun paste(value: String) {
        wait("il cursore nell'editor") { nodes().firstOrNull { it.isEditable && it.isFocused } }
        val clipboard = app.getSystemService(ClipboardManager::class.java)
        instrumentation.runOnMainSync {
            clipboard.setPrimaryClip(ClipData.newPlainText("", value).apply {
                // senza il riquadro di Android su quello che si è copiato, che coprirebbe i pulsanti
                description.extras = PersistableBundle().apply { putBoolean("com.android.systemui.SUPPRESS_CLIPBOARD_OVERLAY", true) }
            })
        }
        // l'editor dice di avere il cursore un attimo prima di ascoltare i tasti: se dopo un po' non c'è niente, si incolla di nuovo
        var next = 0L
        wait("«$value» nell'editor") {
            if (contains(value)) return@wait true
            if (SystemClock.elapsedRealtime() > next) {
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_PASTE)
                next = SystemClock.elapsedRealtime() + 4000
            }
            null
        }
        instrumentation.runOnMainSync { clipboard.clearPrimaryClip() }
    }

    /** «Cerca» sulla tastiera, che si chiude: su uno schermo piccolo coprirebbe quello che si è trovato. */
    fun enter() = instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)

    /** Trascina di un quinto di schermo, piano perché non scivoli oltre: un elemento appena spuntato si vede a metà. */
    fun nudge(down: Boolean) {
        val box = root()?.box() ?: return
        val (x, step) = box.exactCenterX() to box.height() / 5f * if (down) -1 else 1
        val start = SystemClock.uptimeMillis()
        fun send(action: Int, y: Float) = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }.let { automation.injectInputEvent(it, true); it.recycle() }
        val from = box.exactCenterY() - step / 2
        send(MotionEvent.ACTION_DOWN, from)
        for (i in 1..20) {
            send(MotionEvent.ACTION_MOVE, from + step * minOf(i, 15) / 15)
            SystemClock.sleep(16)
        }
        send(MotionEvent.ACTION_UP, from + step)
    }

    /**
     * La voce [name] della barra, in basso o di lato, che ha una accanto all'altra le voci [all]: lo stesso nome può stare anche nel titolo
     * della pagina o su una cartella. La scritta è dentro la voce, che è quella che si preme.
     */
    fun tab(name: String, all: List<String>): AccessibilityNodeInfo? {
        fun AccessibilityNodeInfo.children() = (0 until childCount).mapNotNull(::getChild)
        fun named(item: AccessibilityNodeInfo, wanted: String) = item.children().any { it.says(wanted) }
        return nodes().map { it.children() }.firstOrNull { items -> items.size >= all.size && all.all { n -> items.any { named(it, n) } } }?.first { named(it, name) }
    }

    // ---------------------------------------------------------------- guardare i colori

    fun picture(): Bitmap = wait("una schermata") { automation.takeScreenshot() }.let { shot ->
        if (shot.config == Bitmap.Config.HARDWARE) shot.copy(Bitmap.Config.ARGB_8888, false) else shot
    }

    /** Quanta parte dello schermo, fino a [down] della sua altezza, ha più o meno la tinta di [color]: dice se una pagina, una foto o un video si è disegnato davvero. */
    fun share(color: Int, down: Float = 1f): Float {
        val shot = picture()
        val wanted = FloatArray(3).also { Color.colorToHSV(color, it) }
        val point = FloatArray(3)
        var hit = 0
        var all = 0
        for (y in 0 until (shot.height * down).toInt() step 12) for (x in 0 until shot.width step 12) {
            Color.colorToHSV(shot.getPixel(x, y), point)
            val apart = abs(point[0] - wanted[0]).let { minOf(it, 360 - it) }
            if (apart < 14 && point[1] > 0.55f && point[2] > 0.3f) hit++
            all++
        }
        return hit.toFloat() / all
    }

    // ---------------------------------------------------------------- tagliato o fuori

    /** Che cosa non va in un elemento che si vede: fuori dallo schermo, troppo piccolo da premere, o con la scritta tagliata. Null se va bene. */
    fun flaw(node: AccessibilityNodeInfo): String? {
        val box = node.box()
        @Suppress("DEPRECATION")
        val screen = Point().also { app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(it) }.let { RectF(0f, 0f, it.x.toFloat(), it.y.toFloat()) }
        val density = app.resources.displayMetrics.density
        if (!screen.contains(RectF(box))) return "esce dallo schermo: $box in $screen"
        // la scritta o l'icona sta dentro quello che si preme
        val button = generateSequence(node) { it.parent }.take(3).firstOrNull { it.isClickable }?.box()
        if (button != null && minOf(button.width(), button.height()) < 40 * density) return "è troppo piccolo da premere: ${(button.width() / density).toInt()}×${(button.height() / density).toInt()} dp"
        val text = node.text?.toString() ?: return null
        // le lettere che Compose dà all'accessibilità sono spostate quando il testo è centrato: si guarda l'impaginazione vera
        var flaw: String? = "non si trova come è impaginata la scritta «$text»"
        instrumentation.runOnMainSync {
            for (root in WindowInspector.getGlobalWindowViews().flatMap(::composed)) for (n in root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)) {
                if (n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } != true) continue
                val at = n.boundsInWindow
                if (abs(at.left - box.left) > 2 || abs(at.top - box.top) > 2) continue
                val pages = ArrayList<TextLayoutResult>()
                n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(pages)
                pages.firstOrNull()?.let { flaw = if (at.width < n.size.width - 1 || at.height < n.size.height - 1) "la scritta «$text» esce da dove sta: se ne vede ${at.size} di ${n.size}" else cut(it, text) }
            }
        }
        return flaw
    }

    private fun composed(view: View): List<RootForTest> = listOfNotNull(view as? RootForTest) + if (view is ViewGroup) (0 until view.childCount).flatMap { composed(view.getChildAt(it)) } else emptyList()

    private fun cut(page: TextLayoutResult, text: String): String? {
        // non hasVisualOverflow: col testo centrato confronta la scritta con lo spazio che aveva, e dice sempre di sì
        if (page.didOverflowHeight || (0 until page.lineCount).any { page.isLineEllipsized(it) || page.getLineRight(it) - page.getLineLeft(it) > page.size.width + 1 }) return "la scritta «$text» è tagliata"
        // una parola che va a capo senza trattino: succede quando non sta nella riga. Cinese e giapponese vanno a capo dovunque
        if (page.layoutInput.style.hyphens == Hyphens.Auto) return null
        for (i in 0 until page.lineCount - 1) {
            val end = page.getLineEnd(i)
            if (end in 1 until text.length && text[end - 1].isLetter() && text[end].isLetter() && !spaceless(text[end])) return "la parola si spezza: «${text.take(end)}|${text.drop(end)}»"
        }
        return null
    }

    private fun spaceless(c: Char) = Character.UnicodeScript.of(c.code).let { it == Character.UnicodeScript.HAN || it == Character.UnicodeScript.HIRAGANA || it == Character.UnicodeScript.KATAKANA }
}
