package net.maxeo.casadoc.media

import net.maxeo.casadoc.format.clock
import java.util.Locale

/** «4:05» come nel resto dell'app, ma con le ore quando ci sono: «1:04:05». */
fun longClock(seconds: Double): String {
    if (!seconds.isFinite() || seconds < 3600) return clock(seconds)
    val t = seconds.toLong()
    return "%d:%02d:%02d".format(Locale.ROOT, t / 3600, t / 60 % 60, t % 60)
}
