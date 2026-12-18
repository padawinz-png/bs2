package com.browserscrape.app

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/**
 * Removes metadata from downloaded files without touching the picture or video data.
 *
 * - JPEG: drops EXIF/XMP (APP1), IPTC/Photoshop (APP13), comments and other app blocks. Keeps the
 *   colour profile (ICC), JFIF and Adobe blocks, which affect how it looks. If the photo relied on
 *   EXIF rotation, a tiny EXIF with only the rotation is written back so it isn't shown sideways.
 * - PNG: drops text, time and EXIF chunks. Keeps colour chunks.
 * - WebP: drops EXIF and XMP chunks and clears their flags.
 * - GIF: drops comments and app blocks except the one that makes animations loop.
 * - MP4/MOV: user data, metadata and XMP boxes are blanked into "free" boxes of the same size (so
 *   nothing in the video moves), and creation/modification dates are zeroed.
 *
 * Each function returns true if it changed something. On anything unexpected the file is left as it was.
 */
object MetadataStripper {

    enum class Kind { JPEG, PNG, WEBP, GIF, MP4, OTHER }

    fun detect(head: ByteArray): Kind {
        fun at(i: Int, s: String) = head.size >= i + s.length && (s.indices).all { head[i + it] == s[it].code.toByte() }
        return when {
            head.size >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte() -> Kind.JPEG
            head.size >= 8 && head[0] == 0x89.toByte() && at(1, "PNG") -> Kind.PNG
            at(0, "RIFF") && at(8, "WEBP") -> Kind.WEBP
            at(0, "GIF8") -> Kind.GIF
            at(4, "ftyp") || at(4, "moov") || at(4, "mdat") || at(4, "free") || at(4, "wide") -> Kind.MP4
            else -> Kind.OTHER
        }
    }

    /** Strips [file] in place. Returns true if it changed. */
    fun strip(file: File): Boolean = runCatching {
        val head = ByteArray(16)
        val n = file.inputStream().use { it.read(head) }
        when (detect(head.copyOf(maxOf(n, 0)))) {
            Kind.MP4 -> stripMp4(file)
            Kind.OTHER -> false
            else -> {
                if (file.length() > 200L * 1024 * 1024) return@runCatching false
                val bytes = file.readBytes()
                val out = stripBytes(bytes) ?: return@runCatching false
                if (out.size == bytes.size && out.contentEquals(bytes)) return@runCatching false
                file.writeBytes(out)
                true
            }
        }
    }.getOrDefault(false)

    /** Image formats in memory. Returns the stripped bytes, or null if the format isn't handled or is malformed. */
    fun stripBytes(b: ByteArray): ByteArray? = runCatching {
        when (detect(b.copyOf(minOf(16, b.size)))) {
            Kind.JPEG -> stripJpeg(b)
            Kind.PNG -> stripPng(b)
            Kind.WEBP -> stripWebp(b)
            Kind.GIF -> stripGif(b)
            else -> null
        }
    }.getOrNull()

    // ---- JPEG ----

    private fun stripJpeg(b: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream(b.size)
        out.write(0xFF); out.write(0xD8)
        var i = 2
        var orientation = 1
        var wroteOrientation = false
        while (i + 4 <= b.size) {
            if (b[i] != 0xFF.toByte()) return null
            val marker = b[i + 1].toInt() and 0xFF
            if (marker == 0xFF) { i++; continue } // fill byte
            if (marker == 0xD8 || marker in 0xD0..0xD7 || marker == 0x01) { out.write(b, i, 2); i += 2; continue }
            val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            if (len < 2 || i + 2 + len > b.size) return null
            val segStart = i + 4
            val keep = when (marker) {
                0xE1 -> { // EXIF or XMP: drop, but keep the rotation in a tiny EXIF in its place
                    if (isExif(b, segStart)) orientation = exifOrientation(b, segStart + 6, len - 8)
                    if (orientation != 1 && !wroteOrientation) { out.write(minimalExif(orientation)); wroteOrientation = true }
                    false
                }
                0xE0 -> true // JFIF
                0xE2 -> startsWith(b, segStart, "ICC_PROFILE") // colour profile
                0xEE -> true // Adobe (colour transform)
                in 0xE3..0xEF -> false
                0xFE -> false // comment
                else -> true
            }
            if (marker == 0xDA) { // start of scan: the rest is image data
                out.write(b, i, b.size - i)
                return out.toByteArray()
            }
            if (keep) out.write(b, i, 2 + len)
            i += 2 + len
        }
        return null
    }

    private fun startsWith(b: ByteArray, at: Int, s: String) =
        at + s.length <= b.size && s.indices.all { b[at + it] == s[it].code.toByte() }

    private fun isExif(b: ByteArray, at: Int) = startsWith(b, at, "Exif") && at + 6 <= b.size && b[at + 4] == 0.toByte()

    /** Reads the orientation tag (0x0112) from a TIFF block. 1 = normal. */
    private fun exifOrientation(b: ByteArray, tiff: Int, len: Int): Int = runCatching {
        if (len < 8 || tiff + 8 > b.size) return 1
        val le = b[tiff] == 'I'.code.toByte()
        fun u16(o: Int): Int { val p = tiff + o; return if (le) (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8) else ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF) }
        fun u32(o: Int): Long { val hi = u16(if (le) o + 2 else o).toLong(); val lo = u16(if (le) o else o + 2).toLong(); return (hi shl 16) or lo }
        val ifd = u32(4).toInt()
        if (ifd < 8 || ifd + 2 > len) return 1
        val count = u16(ifd)
        for (e in 0 until count) {
            val o = ifd + 2 + e * 12
            if (o + 12 > len) break
            if (u16(o) == 0x0112) return u16(o + 8).takeIf { it in 1..8 } ?: 1
        }
        1
    }.getOrDefault(1)

    /** An APP1 EXIF block holding only the orientation tag. */
    fun minimalExif(orientation: Int): ByteArray {
        val tiff = byteArrayOf(
            'M'.code.toByte(), 'M'.code.toByte(), 0, 42, 0, 0, 0, 8, // big-endian header, IFD at 8
            0, 1, // one entry
            0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, orientation.toByte(), 0, 0, // orientation, SHORT, 1 value
            0, 0, 0, 0, // no next IFD
        )
        val payload = "Exif".toByteArray() + byteArrayOf(0, 0) + tiff
        val len = payload.size + 2
        return byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), len.toByte()) + payload
    }

    // ---- PNG ----

    private val pngDrop = setOf("tEXt", "zTXt", "iTXt", "tIME", "eXIf")

    private fun stripPng(b: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream(b.size)
        out.write(b, 0, 8)
        var i = 8
        while (i + 12 <= b.size) {
            val len = ((b[i].toLong() and 0xFF) shl 24 or ((b[i + 1].toLong() and 0xFF) shl 16) or ((b[i + 2].toLong() and 0xFF) shl 8) or (b[i + 3].toLong() and 0xFF)).toInt()
            if (len < 0 || i + 12 + len > b.size) return null
            val type = String(b, i + 4, 4, Charsets.US_ASCII)
            if (type !in pngDrop) out.write(b, i, 12 + len)
            i += 12 + len
            if (type == "IEND") return out.toByteArray()
        }
        return null
    }

    // ---- WebP ----

    private fun stripWebp(b: ByteArray): ByteArray? {
        fun le32(o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)
        val body = ByteArrayOutputStream(b.size)
        var i = 12
        val end = minOf(b.size, 8 + le32(4))
        while (i + 8 <= end) {
            val type = String(b, i, 4, Charsets.US_ASCII)
            val len = le32(i + 4)
            if (len < 0) return null
            val total = 8 + len + (len and 1)
            if (i + 8 + len > b.size) return null
            when (type) {
                "EXIF", "XMP " -> {}
                "VP8X" -> {
                    val chunk = b.copyOfRange(i, minOf(i + total, b.size))
                    chunk[8] = (chunk[8].toInt() and 0x08.inv() and 0x04.inv()).toByte() // EXIF and XMP flags off
                    body.write(chunk)
                }
                else -> body.write(b, i, minOf(total, b.size - i))
            }
            i += total
        }
        val content = body.toByteArray()
        val size = content.size + 4
        val head = byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
            size.toByte(), (size shr 8).toByte(), (size shr 16).toByte(), (size shr 24).toByte(),
            'W'.code.toByte(), 'E'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte())
        return head + content
    }

    // ---- GIF ----

    private fun stripGif(b: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream(b.size)
        if (b.size < 13) return null
        var i = 13
        val flags = b[10].toInt() and 0xFF
        if (flags and 0x80 != 0) i += 3 * (1 shl ((flags and 7) + 1))
        if (i > b.size) return null
        out.write(b, 0, i)
        fun skipSubBlocks(from: Int): Int {
            var p = from
            while (p < b.size) {
                val n = b[p].toInt() and 0xFF
                p += 1 + n
                if (n == 0) return p
            }
            return -1
        }
        while (i < b.size) {
            when (b[i].toInt() and 0xFF) {
                0x3B -> { out.write(0x3B); return out.toByteArray() }
                0x21 -> {
                    if (i + 2 > b.size) return null
                    val label = b[i + 1].toInt() and 0xFF
                    val end = skipSubBlocks(i + 2).takeIf { it > 0 } ?: return null
                    val keep = when (label) {
                        0xFE -> false // comment
                        0xFF -> { // application: keep only the looping block
                            val id = if (i + 14 <= b.size) String(b, i + 3, 11, Charsets.US_ASCII) else ""
                            id == "NETSCAPE2.0" || id == "ANIMEXTS1.0"
                        }
                        else -> true // graphic control, plain text
                    }
                    if (keep) out.write(b, i, end - i)
                    i = end
                }
                0x2C -> {
                    if (i + 10 > b.size) return null
                    var p = i + 10
                    val lf = b[i + 9].toInt() and 0xFF
                    if (lf and 0x80 != 0) p += 3 * (1 shl ((lf and 7) + 1))
                    p += 1 // LZW minimum code size
                    val end = skipSubBlocks(p).takeIf { it > 0 } ?: return null
                    out.write(b, i, end - i)
                    i = end
                }
                else -> return null
            }
        }
        return null
    }

    // ---- MP4 / MOV ----

    private val mp4Blank = setOf("udta", "meta", "uuid")
    private val mp4Containers = setOf("moov", "trak", "mdia", "minf")

    private fun stripMp4(file: File): Boolean {
        RandomAccessFile(file, "rw").use { f ->
            return walkMp4(f, 0, f.length(), topLevel = true)
        }
    }

    private fun walkMp4(f: RandomAccessFile, start: Long, end: Long, topLevel: Boolean): Boolean {
        var changed = false
        var pos = start
        val hdr = ByteArray(16)
        while (pos + 8 <= end) {
            f.seek(pos)
            f.readFully(hdr, 0, 8)
            var size = ((hdr[0].toLong() and 0xFF) shl 24) or ((hdr[1].toLong() and 0xFF) shl 16) or ((hdr[2].toLong() and 0xFF) shl 8) or (hdr[3].toLong() and 0xFF)
            val type = String(hdr, 4, 4, Charsets.ISO_8859_1)
            var headerLen = 8
            if (size == 1L) {
                f.readFully(hdr, 8, 8)
                size = (8 until 16).fold(0L) { acc, k -> (acc shl 8) or (hdr[k].toLong() and 0xFF) }
                headerLen = 16
            } else if (size == 0L) size = end - pos
            if (size < headerLen || pos + size > end) break
            when {
                type in mp4Blank -> {
                    // Same size, type "free", contents zeroed: nothing after it moves.
                    f.seek(pos + 4); f.write("free".toByteArray(Charsets.ISO_8859_1))
                    zero(f, pos + headerLen, size - headerLen)
                    changed = true
                }
                type in mp4Containers -> if (walkMp4(f, pos + headerLen, pos + size, topLevel = false)) changed = true
                type == "mvhd" || type == "tkhd" || type == "mdhd" -> { zeroDates(f, pos + headerLen); changed = true }
            }
            pos += size
        }
        return changed
    }

    private fun zeroDates(f: RandomAccessFile, body: Long) {
        f.seek(body)
        val version = f.read()
        f.seek(body + 4)
        f.write(ByteArray(if (version == 1) 16 else 8)) // creation + modification time
    }

    private fun zero(f: RandomAccessFile, from: Long, len: Long) {
        val buf = ByteArray(64 * 1024)
        f.seek(from)
        var left = len
        while (left > 0) {
            val n = minOf(left, buf.size.toLong()).toInt()
            f.write(buf, 0, n)
            left -= n
        }
    }
}
