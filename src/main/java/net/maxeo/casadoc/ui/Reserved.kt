package net.maxeo.casadoc.ui

import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.web.screen.ScreenBar

/**
 * PROVA 1B. Il lasciapassare per Cassaforte, impostazioni, copie di sicurezza e «Dal computer»: le loro schermate lo vogliono come primo argomento, e per
 * farlo serve la finestra del telefono. Lo schermo mandato al browser non è un'attività e non ne ha una: lì quelle schermate non si possono scrivere,
 * lo dice il compilatore e non un controllo da ricordarsi.
 */
class Reserved(activity: MainActivity) {
    init {
        // Android 10 lascerebbe aprire un'attività nostra anche su uno schermo nostro
        @Suppress("DEPRECATION")
        require(!ScreenBar.isOurs(activity.windowManager.defaultDisplay.displayId))
    }
}
