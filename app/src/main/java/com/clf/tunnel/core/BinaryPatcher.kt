package com.clf.tunnel.core

import java.io.File
import java.io.RandomAccessFile

object BinaryPatcher {
    /**
     * Thay mọi lần xuất hiện của [from] bằng [to] ngay trong [file]. Hai chuỗi phải dài bằng nhau
     * để không làm lệch offset trong file ELF. Trả về số chỗ đã thay.
     */
    fun replaceAll(file: File, from: String, to: String, chunkSize: Int = 1 shl 20): Int {
        val needle = from.toByteArray(Charsets.US_ASCII)
        val replacement = to.toByteArray(Charsets.US_ASCII)
        require(needle.isNotEmpty() && needle.size == replacement.size) { "Độ dài chuỗi thay thế phải bằng chuỗi gốc" }
        require(chunkSize >= needle.size)

        val offsets = mutableListOf<Long>()
        RandomAccessFile(file, "rw").use { raf ->
            // Mỗi khối gối lên khối trước (needle.size - 1) byte để không sót chuỗi nằm ở ranh giới.
            val overlap = needle.size - 1
            val buffer = ByteArray(chunkSize + overlap)
            var carried = 0
            var bufferStart = 0L
            while (true) {
                val read = raf.read(buffer, carried, chunkSize)
                if (read < 0) break
                val available = carried + read
                for (i in 0..available - needle.size) {
                    if (buffer[i] == needle[0] && matches(buffer, i, needle)) offsets += bufferStart + i
                }
                val keep = minOf(overlap, available)
                System.arraycopy(buffer, available - keep, buffer, 0, keep)
                bufferStart += available - keep
                carried = keep
            }
            offsets.forEach {
                raf.seek(it)
                raf.write(replacement)
            }
        }
        return offsets.size
    }

    private fun matches(buffer: ByteArray, at: Int, needle: ByteArray): Boolean {
        for (j in needle.indices) if (buffer[at + j] != needle[j]) return false
        return true
    }
}
