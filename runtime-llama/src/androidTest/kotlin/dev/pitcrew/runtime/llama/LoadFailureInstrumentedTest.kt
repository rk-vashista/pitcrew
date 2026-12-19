package dev.pitcrew.runtime.llama

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pitcrew.runtime.llama.LlamaTestSupport.context
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Failures must reach Kotlin as readable [LlamaException]s, not crash the process. Needs no model. */
@RunWith(AndroidJUnit4::class)
class LoadFailureInstrumentedTest {
    private lateinit var dir: File
    private val reasoner by lazy { LlamaReasoner(context) }

    @Before
    fun makeDir() {
        // Lets the app create its external files directory before models are pushed into it.
        context.getExternalFilesDir("models")
        dir = File(context.cacheDir, "bad-model").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun clean() {
        reasoner.release()
        dir.deleteRecursively()
    }

    private fun assertLoadFails(expected: String) = runBlocking {
        try {
            reasoner.load(dir)
            fail("load should have failed")
        } catch (e: LlamaException) {
            assertTrue("unexpected message: ${e.message}", e.message!!.contains(expected))
        }
    }

    @Test
    fun emptyDirectory() = assertLoadFails("No .gguf model file")

    @Test
    fun corruptModelFileSurfacesTheNativeReason() {
        File(dir, "broken.gguf").writeBytes(ByteArray(4096) { 7 })
        assertLoadFails("could not load the model")
    }

    @Test
    fun generatingWithoutAModelFailsCleanly() = runBlocking {
        try {
            reasoner.generate("hello").collect {}
            fail("generate should have failed")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("load()"))
        }
    }
}
