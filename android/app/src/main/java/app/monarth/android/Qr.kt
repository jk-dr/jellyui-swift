package app.monarth.android

/**
 * A QR code of a short text (an invitation's link): bytes, error correction M, versions 1 to 10, as ISO/IEC 18004 has it.
 * `at(x, y)` is true where it is dark. (The mask is always the first: any of the eight is read, the choice only makes the pattern more even.)
 */
class Qr(text: String) {
    val size: Int
    private val dark: Array<BooleanArray>
    private val fixed: Array<BooleanArray>
    fun at(x: Int, y: Int) = dark[y][x]

    init {
        val bytes = text.toByteArray()
        val v = (1..10).firstOrNull { bytes.size * 8 + 4 + (if (it < 10) 8 else 16) <= room(it) * 8 } ?: error("too long for a QR code")
        size = v * 4 + 17
        dark = Array(size) { BooleanArray(size) }; fixed = Array(size) { BooleanArray(size) }
        frame(v)
        lay(woven(v, packed(v, bytes)))
        for (y in 0 until size) for (x in 0 until size) if (!fixed[y][x] && (x + y) % 2 == 0) dark[y][x] = !dark[y][x]
    }

    /** the text as bytes, with its header, filled up to what fits */
    private fun packed(v: Int, bytes: ByteArray): IntArray {
        val bits = ArrayList<Boolean>()
        fun put(n: Int, len: Int) { for (i in len - 1 downTo 0) bits += n shr i and 1 == 1 }
        put(4, 4); put(bytes.size, if (v < 10) 8 else 16); for (b in bytes) put(b.toInt() and 255, 8)
        val full = room(v) * 8
        put(0, minOf(4, full - bits.size)); put(0, (8 - bits.size % 8) % 8)
        var pad = 0xEC
        while (bits.size < full) { put(pad, 8); pad = pad xor 0xEC xor 0x11 }
        return IntArray(full / 8) { i -> (0 until 8).fold(0) { n, k -> n shl 1 or if (bits[i * 8 + k]) 1 else 0 } }
    }

    /** split into blocks, each with its own correction, and woven into one another */
    private fun woven(v: Int, data: IntArray): IntArray {
        val n = BLOCKS[v - 1]; val e = ECC[v - 1]; val all = modules(v) / 8; val short = n - all % n; val len = all / n - e
        val divisor = IntArray(e).also { d -> d[e - 1] = 1; var root = 1; repeat(e) { for (j in 0 until e) { d[j] = times(d[j], root); if (j + 1 < e) d[j] = d[j] xor d[j + 1] }; root = times(root, 2) } }
        var from = 0
        val blocks = List(n) { i -> val l = len + if (i < short) 0 else 1; data.copyOfRange(from, from + l).also { from += l } }
        val checks = blocks.map { b ->
            val r = IntArray(e)
            for (x in b) { val f = x xor r[0]; r.copyInto(r, 0, 1); r[e - 1] = 0; for (j in 0 until e) r[j] = r[j] xor times(divisor[j], f) }
            r
        }
        val out = ArrayList<Int>()
        for (i in 0..len) for (b in blocks) if (i < b.size) out += b[i]
        for (i in 0 until e) for (c in checks) out += c[i]
        return out.toIntArray()
    }

    private fun set(x: Int, y: Int, on: Boolean) { dark[y][x] = on; fixed[y][x] = true }

    /** all that is always there: the three corners, the small squares, the dotted lines, the format and the version */
    private fun frame(v: Int) {
        for (i in 0 until size) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0) }
        for ((cx, cy) in listOf(3 to 3, size - 4 to 3, 3 to size - 4)) for (dy in -4..4) for (dx in -4..4) {
            val x = cx + dx; val y = cy + dy; val d = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
            if (x in 0 until size && y in 0 until size) set(x, y, d != 2 && d != 4)
        }
        val at = squares(v)
        for (i in at.indices) for (j in at.indices) {
            if (i == 0 && j == 0 || i == 0 && j == at.lastIndex || i == at.lastIndex && j == 0) continue
            for (dy in -2..2) for (dx in -2..2) set(at[i] + dx, at[j] + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
        }
        // correction M and mask 0 are both written as 0: only the fixed pattern is left
        val f = 0x5412
        fun bit(i: Int) = f shr i and 1 == 1
        for (i in 0..5) set(8, i, bit(i))
        set(8, 7, bit(6)); set(8, 8, bit(7)); set(7, 8, bit(8))
        for (i in 9..14) set(14 - i, 8, bit(i))
        for (i in 0..7) set(size - 1 - i, 8, bit(i))
        for (i in 8..14) set(8, size - 15 + i, bit(i))
        set(8, size - 8, true)
        if (v >= 7) {
            var r = v; repeat(12) { r = r shl 1 xor (r ushr 11) * 0x1F25 }
            val b = v shl 12 or r
            for (i in 0..17) { val on = b shr i and 1 == 1; val p = size - 11 + i % 3; val q = i / 3; set(p, q, on); set(q, p, on) }
        }
    }

    /** the bits, up and down in pairs of columns from the right */
    private fun lay(data: IntArray) {
        var i = 0; var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (k in 0 until size) for (j in 0..1) {
                val x = right - j; val y = if (right + 1 and 2 == 0) size - 1 - k else k
                if (!fixed[y][x] && i < data.size * 8) { dark[y][x] = data[i shr 3] shr (7 - (i and 7)) and 1 == 1; i++ }
            }
            right -= 2
        }
    }

    private companion object {
        val ECC = intArrayOf(10, 16, 26, 18, 24, 16, 18, 22, 22, 26)
        val BLOCKS = intArrayOf(1, 1, 1, 2, 2, 4, 4, 4, 5, 5)
        fun squares(v: Int): List<Int> {
            if (v == 1) return emptyList()
            val n = v / 7 + 2; val step = (v * 8 + n * 3 + 5) / (n * 4 - 4) * 2
            return listOf(6) + List(n - 1) { v * 4 + 10 - step * (n - 2 - it) }
        }
        fun modules(v: Int): Int { var r = (16 * v + 128) * v + 64; if (v >= 2) { val n = v / 7 + 2; r -= (25 * n - 10) * n - 55; if (v >= 7) r -= 36 }; return r }
        fun room(v: Int) = modules(v) / 8 - ECC[v - 1] * BLOCKS[v - 1]
        fun times(a: Int, b: Int): Int { var z = 0; for (i in 7 downTo 0) { z = z shl 1 xor (z ushr 7) * 0x11D; z = z xor (b ushr i and 1) * a }; return z }
    }
}
