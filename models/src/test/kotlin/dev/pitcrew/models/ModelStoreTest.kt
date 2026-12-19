package dev.pitcrew.models

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val store by lazy { ModelStore(temp.newFolder("models")) }

    private fun write(id: String, path: String, content: String) {
        val target = store.fileFor(id, file(path))
        target.parentFile?.mkdirs()
        target.writeText(content)
    }

    private fun file(path: String) = ModelFile(path, "https://example.com/x", 1, "a".repeat(64))

    @Test
    fun `model is not installed until marked`() {
        write("m", "a.bin", "12345")

        assertNull(store.installedSizeBytes("m"))
    }

    @Test
    fun `marking installs and records the size on disk`() {
        write("m", "a.bin", "12345")
        write("m", "sub/b.bin", "123")

        store.markInstalled("m")

        assertEquals(8L, store.installedSizeBytes("m"))
        assertFalse(File(store.modelDir("m"), ".installed.tmp").exists())
    }

    @Test
    fun `discarding incomplete work keeps installed models`() {
        write("done", "a.bin", "x")
        store.markInstalled("done")
        write("partial", "a.bin.part", "x")

        store.discardIncomplete("done")
        store.discardIncomplete("partial")

        assertTrue(store.modelDir("done").exists())
        assertFalse(store.modelDir("partial").exists())
    }

    @Test
    fun `delete removes an installed model`() {
        write("m", "a.bin", "x")
        store.markInstalled("m")

        store.delete("m")

        assertNull(store.installedSizeBytes("m"))
        assertFalse(store.modelDir("m").exists())
    }

    @Test
    fun `refuses paths that leave the model directory`() {
        assertThrows(IOException::class.java) { store.fileFor("m", file("../other/a.bin")) }
        assertThrows(IOException::class.java) { store.fileFor("m", file("/etc/passwd")) }
    }
}
