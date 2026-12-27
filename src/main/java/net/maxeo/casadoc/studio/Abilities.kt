package net.maxeo.casadoc.studio

import net.maxeo.casadoc.convert.Target
import net.maxeo.casadoc.convert.media.SoundSink
import net.maxeo.casadoc.video.SaveAbilities
import net.maxeo.casadoc.video.SaveFormat
import net.maxeo.casadoc.video.SaveGroup
import net.maxeo.casadoc.video.VideoCodec

/** Il formato audio di `convert/` con cui si scrive [this]. */
internal val SaveFormat.sound: Target get() = Target.valueOf(name)

/** Quello che i codificatori di questo telefono sanno scrivere: non cambia finché l'app è aperta. */
val abilities by lazy {
    SaveAbilities(VideoCodec.entries.filterTo(HashSet()) { SoundSink.encoder(it.mime) != null }, SaveFormat.entries.filterTo(HashSet()) { it.group == SaveGroup.SOUND && SoundSink.can(it.sound) })
}
