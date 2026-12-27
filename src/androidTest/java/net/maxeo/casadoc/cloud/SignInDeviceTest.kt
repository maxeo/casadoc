package net.maxeo.casadoc.cloud

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.maxeo.casadoc.cloud.oauth.SignInActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Andata e ritorno dal browser del dispositivo, con una pagina di accesso finta. Il browser dev'essere già stato aperto una volta. */
@RunWith(AndroidJUnit4::class)
class SignInDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val server = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
    private val page = "http://127.0.0.1:${server.localPort}/authorize?state=s"
    /** Dove porta il collegamento della pagina. */
    @Volatile private var back = ""
    @Volatile private var shown = false

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) try {
                server.accept().use { s ->
                    val first = s.getInputStream().bufferedReader().run { readLine().orEmpty().also { while (!readLine().isNullOrEmpty()) Unit } }
                    // un collegamento grande come la pagina: si tocca in mezzo allo schermo
                    val html = "<meta name=viewport content='width=device-width'><a href='$back' style='position:fixed;inset:0;font-size:40px'>Accesso finto</a>"
                    s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${html.length}\r\nConnection: close\r\n\r\n$html".toByteArray())
                    if ("/authorize" in first) shown = true
                }
            } catch (_: java.io.IOException) {
            }
        }
    }

    @After fun stop() = server.close()

    @Test fun comesBackFromTheBrowser() {
        for (path in listOf(":/oauth2redirect", "://oauth/dropbox", "://oauth/onedrive")) comesBack(path)
    }

    @Test fun closingThePageCancels() {
        // a pagina aperta, e subito: anche prima che il browser arrivi davanti
        for (early in listOf(null, 100L, 700L)) {
            val problem = try {
                signIn("input keyevent BACK", early)
                null
            } catch (e: RemoteException) {
                e.problem
            }
            assertEquals("$early", RemoteProblem.AUTH, problem)
        }
    }

    /** Un indirizzo arrivato quando nessuno sta entrando non fa niente, e non fa cadere l'app. */
    @Test fun strayAddressIsIgnored() {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("${context.packageName}:/oauth2redirect?code=x&state=y")).setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(1500)
        comesBack(":/oauth2redirect")
    }

    /** L'indirizzo di un altro accesso, arrivato mentre si entra, non lo chiude: si torna alla pagina e si finisce. */
    @Test fun addressOfAnotherSignInIsIgnored() = comesBack(":/oauth2redirect") {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("${context.packageName}:/oauth2redirect?code=x&state=y")).setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun comesBack(path: String, meanwhile: () -> Unit = {}) {
        back = "${context.packageName}$path?code=c%2F1&state=s"
        val m = context.resources.displayMetrics
        assertEquals(back, signIn("input tap ${m.widthPixels / 2} ${m.heightPixels / 2}", meanwhile = meanwhile))
    }

    /** Apre la pagina e dà [command] finché l'accesso non finisce: appena arrivata può non essere ancora disegnata. Con [early] il primo parte dopo quei ms. */
    private fun signIn(command: String, early: Long? = null, meanwhile: () -> Unit = {}): String = runBlocking {
        shown = false
        // un emulatore carico può metterci mezzo minuto solo ad aprire il browser
        withTimeout(90_000) {
            val answer = async(Dispatchers.IO) { runCatching { SignInActivity.open(context, page) } }
            if (early != null) {
                delay(early)
                instrumentation.uiAutomation.executeShellCommand(command).close()
            }
            while (!answer.isCompleted && early == null && !shown) delay(200)
            meanwhile()
            while (!answer.isCompleted) {
                delay(1500)
                if ((shown || early != null) && !answer.isCompleted) instrumentation.uiAutomation.executeShellCommand(command).close()
            }
            answer.await().getOrThrow()
        }
    }
}
