package com.clf.tunnel

import com.clf.tunnel.core.BinaryPatcher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BinaryPatcherTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `thay dung moi vi tri ke ca o ranh gioi khoi`() {
        for (prefix in 0..40) {
            val content = "x".repeat(prefix) + "needle" + "y".repeat(7) + "needle"
            val file = tmp.newFile().apply { writeText(content) }
            assertEquals(2, BinaryPatcher.replaceAll(file, "needle", "NEEDLE", chunkSize = 8))
            assertEquals(content.replace("needle", "NEEDLE"), file.readText())
        }
    }

    @Test fun `khong tim thay thi giu nguyen file`() {
        val bytes = ByteArray(100) { it.toByte() }
        val file = tmp.newFile().apply { writeBytes(bytes) }
        assertEquals(0, BinaryPatcher.replaceAll(file, "needle", "NEEDLE", chunkSize = 8))
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `tu choi chuoi khac do dai`() {
        BinaryPatcher.replaceAll(tmp.newFile(), "abc", "abcd")
    }
}
