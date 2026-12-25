package net.maxeo.casadoc.view.cfb

/** I numeri dei formati di Microsoft, col byte meno importante per primo. Fuori dai byte danno IndexOutOfBoundsException. */
fun ByteArray.u8(at: Int): Int = this[at].toInt() and 0xff

fun ByteArray.u16(at: Int): Int = u8(at) or (u8(at + 1) shl 8)

fun ByteArray.i32(at: Int): Int = u16(at) or (u16(at + 2) shl 16)

fun ByteArray.u32(at: Int): Long = i32(at).toLong() and 0xffffffffL

fun ByteArray.i64(at: Int): Long = u32(at) or (u32(at + 4) shl 32)
