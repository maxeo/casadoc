package net.maxeo.casadoc.ui

import android.app.Activity
import androidx.compose.runtime.staticCompositionLocalOf
import net.maxeo.casadoc.web.screen.ScreenBar
import net.maxeo.casadoc.widget.WidgetReceiver

/**
 * Il lasciapassare di quello che si fa solo col telefono in mano: Cassaforte, impostazioni, copie di sicurezza, «Dal computer», fotocamera e microfono.
 * Le loro schermate, dalla prima all'ultimo pezzo, sono sue funzioni, e chi apre la fotocamera o il microfono lo vuole. Per farlo serve una finestra del
 * telefono: lo schermo mandato a un browser non è un'attività e non ne ha una, e lì quel codice non si può scrivere. Lo dice il compilatore.
 */
class Reserved private constructor() {
    constructor(activity: Activity) : this() {
        // Android 10 lascerebbe aprire un'attività nostra anche su uno schermo nostro
        @Suppress("DEPRECATION")
        require(!ScreenBar.isOurs(activity.windowManager.defaultDisplay.displayId))
    }

    /** Un tocco su un widget: arriva dalla schermata iniziale del telefono, e le altre app non lo possono mandare. */
    constructor(@Suppress("UNUSED_PARAMETER") widget: WidgetReceiver) : this()
}

/** Il lasciapassare di questa finestra; null in quella mandata a un browser. */
val LocalReserved = staticCompositionLocalOf<Reserved?> { null }
