package dev.pfongkye.ideas.ai.ondevice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModelStoreTest {
    private val root = tempDir()
    private val store = ModelStore(root)
    private val a = testModel("a")
    private val b = testModel("b")

    private fun install(model: CatalogueModel, bytes: Int) {
        store.modelDir(model).mkdirs()
        store.installedFile(model).writeBytes(ByteArray(bytes))
    }

    private fun partial(model: CatalogueModel, bytes: Int) {
        store.modelDir(model).mkdirs()
        store.partFile(model).writeBytes(ByteArray(bytes))
    }

    @Test
    fun stateReflectsFiles() {
        assertEquals(ModelFileState.NotInstalled, store.state(a))
        partial(a, 5)
        assertEquals(ModelFileState.Partial(5), store.state(a))
        assertFalse(store.isInstalled(a))
        install(a, 9)
        assertEquals(ModelFileState.Installed(9), store.state(a))
        assertTrue(store.isInstalled(a))
    }

    @Test
    fun filesLiveUnderModelIdAndPartHasSuffix() {
        assertEquals(File(root, "a/m.bin"), store.installedFile(a))
        assertEquals(File(root, "a/m.bin.part"), store.partFile(a))
    }

    @Test
    fun deleteOneRemovesInstalledAndPartialAndKeepsOthers() {
        install(a, 10)
        partial(a, 3)
        install(b, 7)
        assertEquals(13L, store.delete(a))
        assertEquals(ModelFileState.NotInstalled, store.state(a))
        assertFalse(store.modelDir(a).exists())
        assertEquals(ModelFileState.Installed(7), store.state(b))
    }

    @Test
    fun deletePartialOnly() {
        partial(a, 4)
        assertEquals(4L, store.delete(a))
        assertEquals(ModelFileState.NotInstalled, store.state(a))
    }

    @Test
    fun deleteAllRemovesEverythingIncludingUnknownFolders() {
        install(a, 10)
        partial(b, 6)
        File(root, "old-model").apply { mkdirs() }.resolve("x.bin").writeBytes(ByteArray(2))
        assertEquals(18L, store.deleteAll())
        assertEquals(0L, store.totalUsedBytes())
        assertTrue(root.exists())
        assertEquals(0, root.listFiles()!!.size)
    }

    @Test
    fun totalsCountPartialFiles() {
        install(a, 10)
        partial(b, 6)
        assertEquals(16L, store.totalUsedBytes())
        assertEquals(10L, store.usedBytes(a))
        assertEquals(6L, store.usedBytes(b))
    }

    @Test
    fun deleteOfMissingModelIsHarmless() {
        assertEquals(0L, store.delete(a))
        assertEquals(0L, ModelStore(File(root, "missing")).totalUsedBytes())
    }

    @Test
    fun removeLegacyModelsDeletesOnlyTheRemovedWhisperFolders() {
        for (id in ModelStore.LEGACY_MODEL_IDS) File(root, id).apply { mkdirs() }.resolve("ggml.bin").writeBytes(ByteArray(7))
        File(root, "whisper-small/ggml.bin.part").writeBytes(ByteArray(3))
        install(a, 9)
        File(root, "future-model").mkdirs()
        assertEquals(7L * ModelStore.LEGACY_MODEL_IDS.size + 3, store.removeLegacyModels())
        ModelStore.LEGACY_MODEL_IDS.forEach { assertFalse(File(root, it).exists()) }
        assertTrue(store.isInstalled(a))
        assertTrue(File(root, "future-model").exists())
        assertEquals(0L, store.removeLegacyModels())
    }
}
