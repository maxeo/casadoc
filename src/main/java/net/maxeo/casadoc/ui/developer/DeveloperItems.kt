package net.maxeo.casadoc.ui.developer

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.developer.DeveloperTool

enum class DeveloperGroup(@StringRes val title: Int) {
    PERFORMANCE(R.string.dev_group_performance), MEDIA(R.string.dev_group_media), FILES(R.string.dev_group_files), TRIALS(R.string.dev_group_trials);

    val items get() = DeveloperItem.entries.filter { it.group == this }
}

/** Gli strumenti delle opzioni sviluppatore: la pagina li disegna e la ricerca delle impostazioni li trova da qui. [tool] per quelli che si accendono, [opens] per quelli con una pagina. */
enum class DeveloperItem(val group: DeveloperGroup, @StringRes val title: Int, @StringRes val detail: Int, val tool: DeveloperTool? = null, val opens: Boolean = false) {
    COUNTER(DeveloperGroup.PERFORMANCE, R.string.dev_counter, R.string.dev_counter_hint, DeveloperTool.COUNTER),
    SLOW_WORK(DeveloperGroup.PERFORMANCE, R.string.dev_slow, R.string.dev_slow_hint, DeveloperTool.SLOW_WORK),

    CODECS(DeveloperGroup.MEDIA, R.string.dev_codecs, R.string.dev_codecs_hint, opens = true),
    PREVIEW_DATA(DeveloperGroup.MEDIA, R.string.dev_preview, R.string.dev_preview_hint, DeveloperTool.PREVIEW_DATA),
    SOFTWARE_DECODERS(DeveloperGroup.MEDIA, R.string.dev_software, R.string.dev_software_hint, DeveloperTool.SOFTWARE_DECODERS),

    INSPECT(DeveloperGroup.FILES, R.string.dev_inspect, R.string.dev_inspect_hint, opens = true),
    WEB_INSPECTION(DeveloperGroup.FILES, R.string.dev_web, R.string.dev_web_hint, DeveloperTool.WEB_INSPECTION),
    SPACE(DeveloperGroup.FILES, R.string.dev_space, R.string.dev_space_hint, opens = true),

    OFFLINE(DeveloperGroup.TRIALS, R.string.dev_offline, R.string.dev_offline_hint, DeveloperTool.OFFLINE),
    FULL_STORAGE(DeveloperGroup.TRIALS, R.string.dev_full, R.string.dev_full_hint, DeveloperTool.FULL_STORAGE),
    LOW_MEMORY(DeveloperGroup.TRIALS, R.string.dev_low_memory, R.string.dev_low_memory_hint, DeveloperTool.LOW_MEMORY),
    CRASH(DeveloperGroup.TRIALS, R.string.dev_make_crash, R.string.dev_make_crash_hint),
    FREEZE(DeveloperGroup.TRIALS, R.string.dev_freeze, R.string.dev_freeze_hint),
    HINTS(DeveloperGroup.TRIALS, R.string.dev_hints, R.string.dev_hints_hint),
}
