package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.Prompt
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.data.Settings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** The image-reading model choice: persistence, selection, fallback and engine switching. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ImageModelChoiceTest {
    private val e2b = testModel(id = "e2b").copy(supportsAudio = true)
    private val e4b = testModel(id = "e4b").copy(supportsAudio = true)
    private val catalogue = ModelCatalogue(listOf(e2b, e4b))

    @Test
    fun choicePersistsAndClears() {
        val settings = Settings(RuntimeEnvironment.getApplication())
        assertNull(settings.onDeviceImageModelId)
        settings.onDeviceImageModelId = "e4b"
        assertEquals("e4b", Settings(RuntimeEnvironment.getApplication()).onDeviceImageModelId)
        settings.onDeviceImageModelId = null
        assertNull(Settings(RuntimeEnvironment.getApplication()).onDeviceImageModelId)
    }

    @Test
    fun theChosenInstalledModelIsPicked() {
        assertEquals("e4b", OnDeviceModelPolicy.pickImageModel(catalogue, "e4b") { true }?.id)
        assertEquals("e2b", OnDeviceModelPolicy.pickImageModel(catalogue, null) { true }?.id)
    }

    @Test
    fun anUninstalledChoiceFallsBackToAutomatic() {
        assertEquals("e2b", OnDeviceModelPolicy.pickImageModel(catalogue, "e4b") { it.id == "e2b" }?.id)
        assertEquals("e2b", OnDeviceModelPolicy.pickImageModel(catalogue, "gone") { true }?.id)
        assertNull(OnDeviceModelPolicy.pickImageModel(catalogue, "e4b") { false })
    }

    @Test
    fun onlyInstalledVisionModelsAreOffered() {
        val textOnly = testModel(id = "text").copy(task = ModelTask.SPEECH_TO_TEXT)
        val cat = ModelCatalogue(listOf(e2b, e4b, textOnly))
        assertEquals(listOf("e4b"), OnDeviceModelPolicy.imageModels(cat) { it.id != "e2b" }.map { it.id })
        assertTrue(OnDeviceModelPolicy.imageModels(cat) { false }.isEmpty())
    }

    private class Engine(val id: String, val events: MutableList<String>) : OnDeviceEngine {
        override suspend fun transcribe(wav: ByteArray, prompt: String) = ""

        override suspend fun generate(prompt: String) = ""

        override suspend fun readImage(image: ByteArray, prompt: String): String {
            events += "read $id"
            return "NONE"
        }

        override fun close() {
            events += "close $id"
        }
    }

    private class Prompts : PromptLoader {
        override fun load(name: String) = Prompt(name, "{{language}}{{labels}}{{feedback}}")
    }

    private fun reader(chosen: () -> String?, events: MutableList<String>): Pair<OnDeviceImageReader, OnDeviceRuntime> {
        val store = ModelStore(tempDir())
        for (m in catalogue.models) {
            store.modelDir(m).mkdirs()
            store.installedFile(m).writeBytes(ByteArray(10))
        }
        val runtime = onDeviceRuntime { path, _ ->
            val id = File(path).parentFile!!.name
            events += "load $id"
            Engine(id, events)
        }
        val preparer = ImagePreparer { _, _, _ -> PreparedImages(listOf(byteArrayOf(1)), PagePlan(1, 1)) }
        return OnDeviceImageReader(catalogue, store, runtime, Prompts(), chosen, preparer = preparer) to runtime
    }

    @Test
    fun theReaderLoadsTheChosenModel() = runTest {
        val events = mutableListOf<String>()
        val (reader, _) = reader({ "e4b" }, events)
        val content = reader.read(File("a.png"), "image/png", null)
        assertEquals(listOf("load e4b", "read e4b", "read e4b"), events)
        assertEquals("e4b", content.model)
    }

    @Test
    fun changingTheChoiceClosesTheOldEngineBeforeLoadingTheNewOne() = runTest {
        val events = mutableListOf<String>()
        var chosen: String? = null
        val (reader, _) = reader({ chosen }, events)
        reader.read(File("a.png"), "image/png", null)
        reader.read(File("b.png"), "image/png", null)
        chosen = "e4b"
        reader.read(File("c.png"), "image/png", null)
        assertEquals(
            listOf("load e2b", "read e2b", "read e2b", "read e2b", "read e2b", "close e2b", "load e4b", "read e4b", "read e4b"),
            events,
        )
    }
}
