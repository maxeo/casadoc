package net.maxeo.casadoc.view.cfb

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Costruisce per le prove un contenitore CFB dai suoi flussi (`"cartella/nome" to byte`), con settori da 512 byte. */
object CompoundBuilder {
    private const val SECTOR = 512
    private const val FREE = -1
    private const val END = -2
    private const val FAT = -3

    private class Node(val name: String, val data: ByteArray?) {
        val children = ArrayList<Node>()
        var index = 0
        var start = END
    }

    fun build(vararg streams: Pair<String, ByteArray>): ByteArray {
        val root = Node("Root Entry", null)
        for ((path, data) in streams) {
            var at = root
            val names = path.split('/')
            for (name in names.dropLast(1)) at = at.children.find { it.name == name } ?: Node(name, null).also(at.children::add)
            at.children += Node(names.last(), data)
        }
        val nodes = ArrayList<Node>()
        fun number(n: Node) {
            n.index = nodes.size
            nodes += n
            n.children.forEach(::number)
        }
        number(root)

        val sectors = ArrayList<ByteArray>()
        val fat = ArrayList<Int>()
        fun store(data: ByteArray): Int {
            if (data.isEmpty()) return END
            val first = sectors.size
            for (at in data.indices step SECTOR) {
                sectors += data.copyOfRange(at, minOf(at + SECTOR, data.size)).copyOf(SECTOR)
                fat += sectors.size
            }
            fat[fat.size - 1] = END
            return first
        }

        var mini = ByteArray(0)
        val miniFat = ArrayList<Int>()
        for (n in nodes) {
            val data = n.data ?: continue
            if (data.size >= 4096) n.start = store(data)
            else if (data.isNotEmpty()) {
                n.start = miniFat.size
                repeat((data.size + 63) / 64) { miniFat += miniFat.size + 1 }
                miniFat[miniFat.size - 1] = END
                mini += data.copyOf((data.size + 63) / 64 * 64)
            }
        }
        root.start = store(mini)
        val miniFatStart = store(ints(miniFat, FREE))
        val folders = ByteBuffer.allocate((nodes.size + 3) / 4 * SECTOR).order(ByteOrder.LITTLE_ENDIAN)
        for (n in nodes) {
            val at = n.index * 128
            folders.position(at)
            folders.put(n.name.toByteArray(Charsets.UTF_16LE))
            folders.putShort(at + 64, (n.name.length * 2 + 2).toShort())
            folders.put(at + 66, (if (n === root) 5 else if (n.data == null) 1 else 2).toByte())
            // i figli in fila, ognuno a destra di quello prima
            val siblings = nodes.find { n in it.children }?.children
            folders.putInt(at + 68, -1)
            folders.putInt(at + 72, siblings?.getOrNull(siblings.indexOf(n) + 1)?.index ?: -1)
            folders.putInt(at + 76, n.children.firstOrNull()?.index ?: -1)
            folders.putInt(at + 116, n.start)
            folders.putInt(at + 120, if (n === root) mini.size else n.data?.size ?: 0)
        }
        val foldersStart = store(folders.array())

        // la tabella descrive anche sé stessa e i settori che ne elencano i pezzi oltre i primi 109
        var tables = 0
        var lists = 0
        while (tables * 128 < sectors.size + tables + lists) {
            tables++
            lists = (maxOf(0, tables - 109) + 126) / 127
        }
        val firstTable = sectors.size
        val firstList = firstTable + tables
        repeat(tables) { fat += FAT }
        repeat(lists) { fat += -4 }
        val table = ints(fat, FREE)
        for (at in table.indices step SECTOR) sectors += table.copyOfRange(at, at + SECTOR)
        for (l in 0 until lists) sectors += ints((0 until 127).map { val t = 109 + l * 127 + it; if (t < tables) firstTable + t else FREE } + (if (l + 1 < lists) firstList + l + 1 else END), FREE)

        val header = ByteBuffer.allocate(SECTOR).order(ByteOrder.LITTLE_ENDIAN)
        header.putLong(-0x1ee54e5e1fee3030L)
        header.putShort(24, 0x3e).putShort(26, 3).putShort(28, 0xfffe.toShort()).putShort(30, 9).putShort(32, 6)
        header.putInt(44, tables).putInt(48, foldersStart).putInt(56, 4096).putInt(60, miniFatStart).putInt(64, 1).putInt(68, if (lists > 0) firstList else END).putInt(72, lists)
        for (i in 0 until 109) header.putInt(76 + i * 4, if (i < tables) firstTable + i else FREE)
        return sectors.fold(java.io.ByteArrayOutputStream().apply { write(header.array()) }) { out, s -> out.apply { write(s) } }.toByteArray()
    }

    private fun ints(values: List<Int>, fill: Int): ByteArray {
        val size = (values.size + 127) / 128 * 128
        val out = ByteBuffer.allocate(size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until size) out.putInt(values.getOrElse(i) { fill })
        return out.array()
    }
}
