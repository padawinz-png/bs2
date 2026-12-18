package com.browserscrape.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MetadataStripperTest {

    // Small stand-ins for real files: the structure the stripper reads, with recognisable image data.
    private val scanData = ByteArray(300) { (it * 7).toByte() }.map { if (it == 0xFF.toByte()) 0 else it }.toByteArray()

    private fun encode(fmt: String): ByteArray = when (fmt) {
        "jpg" -> byteArrayOf(0xFF.toByte(), 0xD8.toByte()) +
            segment(0xE0, "JFIF\u0000".toByteArray() + byteArrayOf(1, 1, 0, 0, 1, 0, 1, 0, 0)) +
            segment(0xDB, ByteArray(65) { it.toByte() }) +
            segment(0xDA, byteArrayOf(1, 1, 0, 0, 63, 0)) + scanData + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        "png" -> byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10) +
            pngChunk("IHDR", byteArrayOf(0, 0, 0, 40, 0, 0, 0, 30, 8, 2, 0, 0, 0)) +
            pngChunk("IDAT", scanData) + pngChunk("IEND", ByteArray(0))
        else -> "GIF89a".toByteArray() + byteArrayOf(40, 0, 30, 0, 0x80.toByte(), 0, 0) + ByteArray(6) +
            byteArrayOf(0x2C, 0, 0, 0, 0, 40, 0, 30, 0, 0, 2) + byteArrayOf(5) + scanData.copyOf(5) + byteArrayOf(0) + byteArrayOf(0x3B)
    }

    /** The picture data: everything from the start of scan (JPEG), the IHDR/IDAT chunks (PNG), the image block (GIF). */
    private fun pixels(b: ByteArray): ByteArray {
        val s = String(b, Charsets.ISO_8859_1)
        return when {
            b[0] == 0xFF.toByte() -> b.copyOfRange(s.indexOf("\u00FF\u00DA"), b.size)
            s.startsWith("\u0089PNG") -> b.copyOfRange(s.indexOf("IHDR") - 4, s.indexOf("IHDR") + 21) + b.copyOfRange(s.indexOf("IDAT") - 4, b.size)
            else -> b.copyOfRange(s.lastIndexOf(",\u0000\u0000\u0000\u0000("), b.size)
        }
    }

    private fun contains(hay: ByteArray, needle: String): Boolean = String(hay, Charsets.ISO_8859_1).contains(needle)

    private fun segment(marker: Int, payload: ByteArray): ByteArray {
        val len = payload.size + 2
        return byteArrayOf(0xFF.toByte(), marker.toByte(), (len shr 8).toByte(), len.toByte()) + payload
    }

    /** EXIF with orientation 6 plus a GPS-looking string, so we can tell it was removed. */
    private fun exif(orientation: Int): ByteArray {
        val tiff = byteArrayOf('M'.code.toByte(), 'M'.code.toByte(), 0, 42, 0, 0, 0, 8, 0, 1,
            0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, orientation.toByte(), 0, 0, 0, 0, 0, 0) + "SECRET-GPS-CAMERA".toByteArray()
        return "Exif".toByteArray() + byteArrayOf(0, 0) + tiff
    }

    @Test
    fun jpegDropsExifCommentsXmpKeepsPixelsAndRotation() {
        val jpg = encode("jpg")
        val withMeta = jpg.copyOfRange(0, 2) +
            segment(0xE1, exif(6)) +
            segment(0xE1, "http://ns.adobe.com/xap/1.0/\u0000<x:xmpmeta>SECRET-XMP</x:xmpmeta>".toByteArray()) +
            segment(0xFE, "SECRET-COMMENT".toByteArray()) +
            segment(0xED, "Photoshop 3.0\u0000SECRET-IPTC".toByteArray()) +
            jpg.copyOfRange(2, jpg.size)
        val out = MetadataStripper.stripBytes(withMeta)!!
        assertFalse(contains(out, "SECRET"))
        assertTrue(contains(out, "Exif")) // the tiny rotation-only EXIF
        assertArrayEquals(pixels(jpg), pixels(out))
        assertTrue(out.size < withMeta.size)
    }

    @Test
    fun jpegWithoutRotationGetsNoExif() {
        val jpg = encode("jpg")
        val withMeta = jpg.copyOfRange(0, 2) + segment(0xE1, exif(1)) + jpg.copyOfRange(2, jpg.size)
        val out = MetadataStripper.stripBytes(withMeta)!!
        assertFalse(contains(out, "Exif"))
        assertArrayEquals(pixels(jpg), pixels(out))
    }

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val crc = java.util.zip.CRC32().apply { update(type.toByteArray()); update(data) }.value
        fun be(v: Long) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
        return be(data.size.toLong()) + type.toByteArray() + data + be(crc)
    }

    @Test
    fun pngDropsTextChunks() {
        val png = encode("png")
        val withMeta = png.copyOfRange(0, 33) + pngChunk("tEXt", "Author\u0000SECRET".toByteArray()) +
            pngChunk("tIME", ByteArray(7)) + png.copyOfRange(33, png.size)
        val out = MetadataStripper.stripBytes(withMeta)!!
        assertFalse(contains(out, "SECRET"))
        assertFalse(contains(out, "tIME"))
        assertArrayEquals(pixels(png), pixels(out))
    }

    @Test
    fun gifDropsCommentsKeepsLoop() {
        val gif = encode("gif")
        // Insert a comment block and a NETSCAPE loop block right after the header + palette.
        val flags = gif[10].toInt() and 0xFF
        val headerLen = 13 + if (flags and 0x80 != 0) 3 * (1 shl ((flags and 7) + 1)) else 0
        val comment = byteArrayOf(0x21, 0xFE.toByte(), 6) + "SECRET".toByteArray() + byteArrayOf(0)
        val loop = byteArrayOf(0x21, 0xFF.toByte(), 11) + "NETSCAPE2.0".toByteArray() + byteArrayOf(3, 1, 0, 0, 0)
        val withMeta = gif.copyOfRange(0, headerLen) + comment + loop + gif.copyOfRange(headerLen, gif.size)
        val out = MetadataStripper.stripBytes(withMeta)!!
        assertFalse(contains(out, "SECRET"))
        assertTrue(contains(out, "NETSCAPE2.0"))
        assertArrayEquals(pixels(gif), pixels(out))
    }

    @Test
    fun webpDropsExifAndClearsFlag() {
        fun le(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        fun chunk(t: String, d: ByteArray) = t.toByteArray() + le(d.size) + d + (if (d.size % 2 == 1) byteArrayOf(0) else byteArrayOf())
        val vp8x = chunk("VP8X", byteArrayOf(0x0C, 0, 0, 0, 9, 0, 0, 9, 0, 0))
        val body = vp8x + chunk("VP8L", byteArrayOf(1, 2, 3, 4, 5)) + chunk("EXIF", "SECRET".toByteArray()) + chunk("XMP ", "SECRET2".toByteArray())
        val webp = "RIFF".toByteArray() + le(body.size + 4) + "WEBP".toByteArray() + body
        val out = MetadataStripper.stripBytes(webp)!!
        assertFalse(contains(out, "SECRET"))
        assertEquals(0, out[20].toInt() and 0x0C) // VP8X flags byte
        val riffSize = (out[4].toInt() and 0xFF) or ((out[5].toInt() and 0xFF) shl 8)
        assertEquals(out.size - 8, riffSize)
        assertTrue(contains(out, "VP8L"))
    }

    @Test
    fun mp4BlanksUserDataAndDatesWithoutMovingAnything() {
        fun box(type: String, body: ByteArray): ByteArray {
            val len = body.size + 8
            return byteArrayOf((len shr 24).toByte(), (len shr 16).toByte(), (len shr 8).toByte(), len.toByte()) + type.toByteArray() + body
        }
        val mvhd = box("mvhd", byteArrayOf(0, 0, 0, 0) + byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x18) + ByteArray(88))
        val udta = box("udta", box("\u00A9xyz".toByteArray(Charsets.ISO_8859_1).toString(Charsets.ISO_8859_1), "SECRET+51.5-0.1".toByteArray()))
        val moov = box("moov", mvhd + udta)
        val mdat = box("mdat", ByteArray(64) { it.toByte() })
        val file = File.createTempFile("bstest", ".mp4")
        val original = box("ftyp", "isom".toByteArray() + ByteArray(4)) + moov + mdat
        file.writeBytes(original)
        assertTrue(MetadataStripper.strip(file))
        val out = file.readBytes()
        file.delete()
        assertEquals(original.size, out.size)
        assertFalse(contains(out, "SECRET"))
        assertFalse(contains(out, "udta"))
        assertTrue(contains(out, "free"))
        // mdat untouched, at the same place
        assertArrayEquals(original.copyOfRange(original.size - 72, original.size), out.copyOfRange(out.size - 72, out.size))
        // dates zeroed
        val m = String(out, Charsets.ISO_8859_1).indexOf("mvhd") + 4
        assertArrayEquals(ByteArray(8), out.copyOfRange(m + 4, m + 12))
    }

    @Test
    fun numbering() {
        assertEquals(0, ImageDownloader.highestNumber(listOf("a.jpg"), "Cats"))
        assertEquals(12, ImageDownloader.highestNumber(listOf("Cats3.jpg", "cats12.PNG", "Catsx.jpg", "Dogs40.jpg", "Cats7.mp4", "Cats_99.jpg"), "Cats"))
    }
}
