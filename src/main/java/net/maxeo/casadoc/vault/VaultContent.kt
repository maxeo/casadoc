package net.maxeo.casadoc.vault

import java.io.InputStream
import java.nio.channels.SeekableByteChannel
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.CopyRule
import net.maxeo.casadoc.content.KeepsPlace

/** Un file della cassaforte per i visori: si legge decifrandolo a pezzi, e a cassaforte chiusa non si legge più. In Massima una copia in chiaro si chiede. */
class VaultContent(private val store: SealedStore, val item: String, private val entry: SealedEntry, level: VaultLevel, private val places: VaultPlaces? = null) : Content, KeepsPlace {
    val path get() = entry.path
    override val name = entry.path.substringAfterLast('/')
    override val size get() = entry.size
    override val copies = if (level == VaultLevel.MAXIMUM) CopyRule.ASK else CopyRule.FREE
    override fun stream(): InputStream = store.stream(item, entry.path)
    override fun channel(): SeekableByteChannel = store.channel(item, entry.path)

    /** Da dare a un'altra app col nome [name]: resta leggibile anche a cassaforte chiusa, finché non lo si chiude. */
    fun lend(name: String): LentContent = store.lend(item, path, name)

    override fun place(kind: String) = places?.get(item, path, kind)
    override fun keep(kind: String, value: String?) {
        places?.put(item, path, kind, value)
    }

    override fun equals(other: Any?) = other is VaultContent && other.item == item && other.entry.sha256 == entry.sha256 && other.path == path
    override fun hashCode() = item.hashCode() * 31 + path.hashCode()
}
