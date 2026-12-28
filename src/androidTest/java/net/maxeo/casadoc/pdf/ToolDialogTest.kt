package net.maxeo.casadoc.pdf

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.ui.SecretField
import net.maxeo.casadoc.ui.pdf.ToolDialogBody
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** La finestra di una password misurata senza posto, come capita a volte appena aperta: il campo chiede il fuoco e l'app resta in piedi. */
@RunWith(AndroidJUnit4::class)
class ToolDialogTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun askingForFocusWithoutRoomDoesNotCrash() {
        var focused = false
        val room = mutableStateOf(0.dp)
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val width by room
                    Box(Modifier.requiredSize(width)) {
                        val focus = remember { FocusRequester() }
                        ToolDialogBody("Password", "OK", true, {}, {}) {
                            SecretField("", "Password", null, Modifier.focusRequester(focus).onFocusChanged { focused = it.hasFocus }) { }
                            // subito, senza posto, e di nuovo quando il posto arriva
                            LaunchedEffect(width) { focus.requestFocus() }
                        }
                    }
                }
            }
            // la caduta arriva dal giro dopo: bisogna lasciarlo passare
            Thread.sleep(2_000)
            scenario.onActivity { room.value = 320.dp }
            Thread.sleep(1_000)
            scenario.onActivity { assertTrue(focused) }
        }
    }
}
