package net.maxeo.casadoc.vault

import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.CopyRule
import java.io.InputStream
import java.nio.channels.SeekableByteChannel

/** Un file della cassaforte per i visori: si legge decifrandolo a pezzi, e a cassaforte chiusa non si legge più. In Massima una copia in chiaro si chiede. */
class VaultContent(private val store: SealedStore, val item: String, private val entry: SealedEntry, level: VaultLevel) : Content {
    val path get() = entry.path
    override val name = entry.path.substringAfterLast('/')
    override val size get() = entry.size
    override val copies = if (level == VaultLevel.MAXIMUM) CopyRule.ASK else CopyRule.FREE
    override fun stream(): InputStream = store.stream(item, entry.path)
    override fun channel(): SeekableByteChannel = store.channel(item, entry.path)

    override fun equals(other: Any?) = other is VaultContent && other.item == item && other.entry.sha256 == entry.sha256 && other.path == path
    override fun hashCode() = item.hashCode() * 31 + path.hashCode()
}
