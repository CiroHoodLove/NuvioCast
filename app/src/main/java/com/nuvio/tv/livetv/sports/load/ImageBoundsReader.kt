package com.nuvio.tv.livetv.sports.load

data class ImageBounds(val width: Int, val height: Int) {
    fun isValidCrest(minSidePx: Int = 32, minAspect: Double = 0.5, maxAspect: Double = 2.0): Boolean {
        if (width < minSidePx || height < minSidePx) return false
        val ratio = width.toDouble() / height.toDouble()
        return ratio in minAspect..maxAspect
    }
}

/**
 * Pure Kotlin header-only image dimension parser (zero Bitmap allocation).
 * Supports PNG, JPEG, and WebP (VP8, VP8L, VP8X).
 */
object ImageBoundsReader {

    fun readBounds(bytes: ByteArray, contentType: String? = null): ImageBounds? {
        if (bytes.size < 12) return null
        val ct = contentType?.substringBefore(';')?.trim()?.lowercase()
        return when {
            isPng(bytes) -> readPng(bytes)
            isJpeg(bytes) -> readJpeg(bytes)
            isWebp(bytes) -> readWebp(bytes)
            ct == "image/png" -> readPng(bytes)
            ct == "image/jpeg" || ct == "image/jpg" -> readJpeg(bytes)
            ct == "image/webp" -> readWebp(bytes)
            else -> null
        }
    }

    private fun isPng(b: ByteArray): Boolean =
        b.size >= 24 &&
            b[0] == 0x89.toByte() && b[1] == 0x50.toByte() &&
            b[2] == 0x4E.toByte() && b[3] == 0x47.toByte() &&
            b[4] == 0x0D.toByte() && b[5] == 0x0A.toByte() &&
            b[6] == 0x1A.toByte() && b[7] == 0x0A.toByte()

    private fun readPng(b: ByteArray): ImageBounds? {
        if (!isPng(b)) return null
        // IHDR width at offset 16, height at offset 20 (big-endian uint32)
        val w = readIntBE(b, 16)
        val h = readIntBE(b, 20)
        return if (w > 0 && h > 0) ImageBounds(w, h) else null
    }

    private fun isJpeg(b: ByteArray): Boolean =
        b.size >= 4 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()

    private fun readJpeg(b: ByteArray): ImageBounds? {
        if (!isJpeg(b)) return null
        var i = 2
        while (i + 3 < b.size) {
            if (b[i] != 0xFF.toByte()) {
                i++
                continue
            }
            while (i < b.size && b[i] == 0xFF.toByte()) i++
            if (i >= b.size) return null
            val marker = b[i].toInt() and 0xFF
            i++
            if (marker == 0xD9 || marker == 0xDA) return null // EOI / SOS
            if (marker == 0x01 || marker in 0xD0..0xD8) continue // standalone marker
            if (i + 1 >= b.size) return null
            val segLen = readUInt16BE(b, i)
            if (segLen < 2 || i + segLen > b.size) return null
            // SOF0..SOF15 except DHT(C4), JPG(C8), DAC(CC)
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                if (i + 7 > b.size) return null
                val h = readUInt16BE(b, i + 3)
                val w = readUInt16BE(b, i + 5)
                return if (w > 0 && h > 0) ImageBounds(w, h) else null
            }
            i += segLen
        }
        return null
    }

    private fun isWebp(b: ByteArray): Boolean =
        b.size >= 16 &&
            b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() &&
            b[2] == 'F'.code.toByte() && b[3] == 'F'.code.toByte() &&
            b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte() &&
            b[10] == 'B'.code.toByte() && b[11] == 'P'.code.toByte()

    private fun readWebp(b: ByteArray): ImageBounds? {
        if (!isWebp(b)) return null
        val c0 = b[12].toInt().toChar()
        val c1 = b[13].toInt().toChar()
        val c2 = b[14].toInt().toChar()
        val c3 = b[15].toInt().toChar()
        val chunk = "$c0$c1$c2$c3"
        return when (chunk) {
            "VP8X" -> {
                if (b.size < 30) return null
                val w = 1 + readUInt24LE(b, 24)
                val h = 1 + readUInt24LE(b, 27)
                ImageBounds(w, h)
            }
            "VP8L" -> {
                if (b.size < 25 || b[20] != 0x2F.toByte()) return null
                val b0 = b[21].toInt() and 0xFF
                val b1 = b[22].toInt() and 0xFF
                val b2 = b[23].toInt() and 0xFF
                val b3 = b[24].toInt() and 0xFF
                val w = 1 + (((b1 and 0x3F) shl 8) or b0)
                val h = 1 + (((b3 and 0x0F) shl 10) or (b2 shl 2) or ((b1 and 0xC0) shr 6))
                ImageBounds(w, h)
            }
            "VP8 " -> {
                if (b.size < 30) return null
                if (b[23] != 0x9D.toByte() || b[24] != 0x01.toByte() || b[25] != 0x2A.toByte()) {
                    return null
                }
                val w = readUInt16LE(b, 26) and 0x3FFF
                val h = readUInt16LE(b, 28) and 0x3FFF
                if (w > 0 && h > 0) ImageBounds(w, h) else null
            }
            else -> null
        }
    }

    private fun readIntBE(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0xFF) shl 24) or
            ((b[offset + 1].toInt() and 0xFF) shl 16) or
            ((b[offset + 2].toInt() and 0xFF) shl 8) or
            (b[offset + 3].toInt() and 0xFF)

    private fun readUInt16BE(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0xFF) shl 8) or (b[offset + 1].toInt() and 0xFF)

    private fun readUInt16LE(b: ByteArray, offset: Int): Int =
        (b[offset].toInt() and 0xFF) or ((b[offset + 1].toInt() and 0xFF) shl 8)

    private fun readUInt24LE(b: ByteArray, offset: Int): Int =
        (b[offset].toInt() and 0xFF) or
            ((b[offset + 1].toInt() and 0xFF) shl 8) or
            ((b[offset + 2].toInt() and 0xFF) shl 16)
}
