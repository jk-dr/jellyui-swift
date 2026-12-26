package app.monarth.android

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.extractor.MpegAudioUtil
import java.io.File
import java.io.RandomAccessFile

/** A saved song for the player. An MP3's first frame often holds a rough table of places to skip to, and the player goes by it even
 *  when it is told to count the frames: a skip then lands up to a second from the time shown, and the lyrics and the joins with the
 *  next song are out. So the table is left out of what the player reads (the file stays as it is). */
@OptIn(UnstableApi::class)
class SavedSource(private val d: FileDataSource = FileDataSource()) : DataSource by d {
    private var patch: Pair<Int, ByteArray>? = null
    private var at = 0L

    override fun open(dataSpec: DataSpec): Long {
        patch = dataSpec.uri.path?.let { p -> runCatching { untabled(File(p)) }.getOrNull() }
        at = dataSpec.position
        return d.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val n = d.read(buffer, offset, length)
        if (n == C.RESULT_END_OF_INPUT) return n
        patch?.let { (from, x) ->
            val a = maxOf(at, from.toLong()); val b = minOf(at + n, from.toLong() + x.size)
            if (a < b) x.copyInto(buffer, offset + (a - at).toInt(), (a - from).toInt(), (b - from).toInt())
        }
        at += n
        return n
    }

    companion object {
        /** The bytes of an MP3's first frame from its "Xing" or "Info" mark on, without the table, and where they go in the file. Null: there is none. */
        fun untabled(f: File): Pair<Int, ByteArray>? = RandomAccessFile(f, "r").use { r ->
            val h = ByteArray(10)
            if (r.length() < 4096) return null
            r.readFully(h)
            var start = 0L
            if (h[0] == 'I'.code.toByte() && h[1] == 'D'.code.toByte() && h[2] == '3'.code.toByte())
                start = 10L + ((h[6].toInt() and 127) shl 21 or ((h[7].toInt() and 127) shl 14) or ((h[8].toInt() and 127) shl 7) or (h[9].toInt() and 127)) + (if (h[5].toInt() and 0x10 != 0) 10 else 0)
            if (start + 4096 > r.length() || start > Int.MAX_VALUE - 8192) return null
            r.seek(start)
            val x = ByteArray(minOf(8192L, r.length() - start).toInt()); r.readFully(x)
            fun int(i: Int) = (x[i].toInt() and 255 shl 24) or (x[i + 1].toInt() and 255 shl 16) or (x[i + 2].toInt() and 255 shl 8) or (x[i + 3].toInt() and 255)
            val head = MpegAudioUtil.Header()
            // (some files have empty bytes between their tags and the first frame)
            val i = (0 until 4096 - 4).firstOrNull { head.setForHeaderData(int(it)) } ?: return null
            val mark = i + if (head.version and 1 != 0) (if (head.channels != 1) 36 else 21) else (if (head.channels != 1) 21 else 13)
            val end = i + head.frameSize
            if (end > x.size || mark + 8 > end || int(mark) != XING && int(mark) != INFO) return null
            val flags = int(mark + 4)
            if (flags and 4 == 0 || flags and 1 == 0) return null
            val table = mark + 8 + 4 + (if (flags and 2 != 0) 4 else 0)
            if (table + 100 > end) return null
            val out = ByteArray(end - mark)
            x.copyInto(out, 0, mark, table)
            x.copyInto(out, table - mark, table + 100, end)
            "Xing".forEachIndexed { k, c -> out[k] = c.code.toByte() } // ("Info" says the bitrate never changes: skips are then worked out from it, as roughly)
            out[7] = (flags and 4.inv()).toByte()
            (start + mark).toInt() to out
        }
        private const val XING = 0x58696e67
        private const val INFO = 0x496e666f
    }
}
