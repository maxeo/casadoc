@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import androidx.media3.transformer.EncoderUtil
import net.maxeo.casadoc.convert.Target
import net.maxeo.casadoc.convert.media.SoundSink
import net.maxeo.casadoc.video.ExportPlan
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

/**
 * La misura a cui i codificatori di questo telefono fanno arrivare il video di [plan] in [codec], se è più piccola di quella voluta: Transformer rimpicciolisce
 * da sé, senza dirlo. Null se ci arrivano, o se non si comprime niente.
 */
internal fun shrunk(plan: ExportPlan, codec: VideoCodec): Pair<Int, Int>? {
    if (plan.plainCut) return null
    // si prova come sta di solito nel file, coricato: i limiti dei codificatori sono scritti così
    val long = maxOf(plan.width, plan.height)
    val short = minOf(plan.width, plan.height)
    val most = EncoderUtil.getSupportedEncoders(codec.mime).mapNotNull { EncoderUtil.getSupportedResolution(it, codec.mime, long, short) }.maxByOrNull { it.width.toLong() * it.height } ?: return null
    // qualche punto in meno è solo l'allineamento che vuole il codificatore
    if (most.width >= long * 9 / 10) return null
    return if (plan.width >= plan.height) most.width to most.height else most.height to most.width
}
