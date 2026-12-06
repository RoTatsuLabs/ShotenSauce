package org.koitharu.kotatsu.mtl.data

/**
 * File names stored inside a project are bare names (`<pageId>.jpg`), never
 * paths. Checking them at the boundary stops a hand-edited or imported scene
 * from pointing outside its project folder.
 */
object SceneFiles {
    fun isSafe(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." &&
            !name.contains('/') && !name.contains('\\')

    /**
     * The largest page a scene may claim. A page is rendered into a bitmap of
     * `width x height` ARGB, so a scene asking for 60,000 px would allocate
     * ~14 GB before anything is drawn. Every imported page is capped at 3,000 by
     * `ImportRepository`, and a scan that big is already generous; anything past
     * this is a corrupt or hostile file, not a page.
     */
    const val MAX_PAGE_EDGE = 6000

    fun clampEdge(value: Int): Int = value.coerceIn(1, MAX_PAGE_EDGE)

    /**
     * The power-of-two sample factor that brings a decode within [target] on
     * its longest edge, or 1 when it is already inside.
     *
     * Both the importer and the page cache use it: a compressed image can claim
     * 20,000 px in a few kilobytes, and decoding it at native size is gigabytes.
     */
    /**
     * True when [bytes] looks like a whole image file, not a transfer that ended
     * early.
     *
     * A truncated JPEG still decodes: the rows that arrived are there and the rest
     * comes out black, which is how a page could arrive cropped. The end marker is
     * cheap to check and catches exactly that, so a short read is a skipped file
     * rather than a half page on the canvas.
     */
    fun isCompleteImage(bytes: ByteArray): Boolean {
        if (bytes.size < 16) return false
        return complete(
            head = bytes.copyOfRange(0, minOf(16, bytes.size)),
            tail = bytes.copyOfRange(maxOf(0, bytes.size - 64), bytes.size),
            size = bytes.size.toLong(),
        )
    }

    /** The same check for a file already on disk, reading only its two ends. */
    fun isCompleteImage(file: java.io.File): Boolean {
        val size = file.length()
        if (size < 16) return false
        return runCatching {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(minOf(16, size.toInt()))
                raf.readFully(head)
                val tailSize = minOf(64, size.toInt())
                raf.seek(size - tailSize)
                val tail = ByteArray(tailSize)
                raf.readFully(tail)
                complete(head, tail, size)
            }
        }.getOrDefault(false)
    }

    private fun complete(head: ByteArray, tail: ByteArray, size: Long): Boolean {
        fun byte(value: Int) = value.toByte()
        // JPEG: starts FF D8 and still has its FF D9 end marker.
        if (head.size >= 2 && head[0] == byte(0xFF) && head[1] == byte(0xD8)) {
            return tail.indices.any { index ->
                index + 1 < tail.size && tail[index] == byte(0xFF) && tail[index + 1] == byte(0xD9)
            }
        }
        // PNG: signature, and the IEND chunk with its fixed CRC at the end.
        if (head.size >= 4 && head[0] == byte(0x89) && head[1] == byte(0x50) &&
            head[2] == byte(0x4E) && head[3] == byte(0x47)
        ) {
            val iend = byteArrayOf(0x49, 0x45, 0x4E, 0x44, byte(0xAE), 0x42, 0x60, byte(0x82))
            return tail.size >= iend.size && tail.copyOfRange(tail.size - iend.size, tail.size)
                .contentEquals(iend)
        }
        // GIF: the trailer byte.
        if (head.size >= 3 && head[0] == byte('G'.code) && head[1] == byte('I'.code) &&
            head[2] == byte('F'.code)
        ) {
            return tail.isNotEmpty() && tail[tail.size - 1] == byte(0x3B)
        }
        // WebP: RIFF, and the declared size is the file length minus eight.
        if (head.size >= 12 && head[0] == byte('R'.code) && head[8] == byte('W'.code)) {
            val declared = (head[4].toInt() and 0xFF) or
                ((head[5].toInt() and 0xFF) shl 8) or
                ((head[6].toInt() and 0xFF) shl 16) or
                ((head[7].toInt() and 0xFF) shl 24)
            return declared + 8L == size
        }
        // Anything else is left to the decoder.
        return true
    }
    fun sampleSize(width: Int, height: Int, target: Int): Int {
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= target) {
            longest /= 2
            sample *= 2
        }
        return sample
    }
}
