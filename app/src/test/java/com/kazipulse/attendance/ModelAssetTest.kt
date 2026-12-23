package com.kazipulse.attendance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * Guards the bundled face recognition model against accidental replacement or corruption.
 * The expected digest matches the file used by tools/face_benchmark.py for the LFW evaluation
 * recorded in docs/benchmarks/lfw_mobilefacenet_aligned.json.
 */
class ModelAssetTest {

    private fun locateAsset(): File {
        val candidates = listOf(
            File("src/main/assets/mobilefacenet.tflite"),
            File("app/src/main/assets/mobilefacenet.tflite")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("mobilefacenet.tflite not found from working dir ${File(".").absolutePath}")
    }

    @Test
    fun bundledModel_matchesBenchmarkedFile() {
        val file = locateAsset()
        val bytes = file.readBytes()
        assertEquals(5_233_396, bytes.size)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        assertEquals("d8ba40c0127fb8ca9917e8fddc79bbbda063657bc92a496d34da0bc8a760443b", hex)
        // LiteRT flatbuffer files start with the "TFL3" identifier at bytes 4..7.
        assertEquals("TFL3", String(bytes, 4, 4, Charsets.US_ASCII))
    }

    @Test
    fun bundledModel_isNotCompressedOrTruncatedInResources() {
        val file = locateAsset()
        assertTrue(file.length() > 5_000_000)
        val head = file.inputStream().use { s ->
            val b = ByteArray(8)
            val n = s.read(b)
            assertEquals(8, n)
            b
        }
        // Flatbuffer root table offset is the first 4 bytes (little-endian, non-zero).
        val root = (head[0].toInt() and 0xff) or ((head[1].toInt() and 0xff) shl 8) or
            ((head[2].toInt() and 0xff) shl 16) or ((head[3].toInt() and 0xff) shl 24)
        assertTrue(root in 8 until 4096)
    }
}
