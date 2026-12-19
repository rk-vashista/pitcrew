package dev.pitcrew.runtime.sherpa

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Locates the models and WAV files pushed to the test app's external files directory:
 * `/sdcard/Android/data/dev.pitcrew.runtime.sherpa.test/files/models/<id>/`.
 * See runtime-sherpa/README.md for how to push them.
 */
object TestFiles {
    private val root: File
        get() = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null)!!

    fun modelDir(id: String): File =
        File(root, "models/$id").also { require(it.isDirectory) { "Model '$id' not pushed to $it" } }

    fun wav(name: String): FloatArray = readWav(File(root, "models/test_wavs/$name"))

    /** Reads a 16-bit PCM mono WAV file as floats in `[-1, 1]`. */
    fun readWav(file: File): FloatArray {
        val bytes = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var dataStart = -1
        var dataLen = 0
        while (pos + 8 <= bytes.limit()) {
            val id = String(bytes.array(), pos, 4)
            val len = bytes.getInt(pos + 4)
            if (id == "data") {
                dataStart = pos + 8
                dataLen = minOf(len, bytes.limit() - dataStart)
                break
            }
            pos += 8 + len + (len and 1)
        }
        require(dataStart >= 0) { "No data chunk in $file" }
        require(bytes.getShort(22).toInt() == 1) { "Expected mono WAV" }
        require(bytes.getInt(24) == 16_000) { "Expected 16 kHz WAV" }
        require(bytes.getShort(34).toInt() == 16) { "Expected 16-bit WAV" }
        return FloatArray(dataLen / 2) { bytes.getShort(dataStart + it * 2) / 32768f }
    }
}
