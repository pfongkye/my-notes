package dev.pfongkye.ideas.learn.curriculum

import dev.pfongkye.ideas.ai.Prompt
import dev.pfongkye.ideas.ai.PromptLoader
import java.io.File

/** Shared helpers of the curriculum tests. */
object CurriculumTestSupport {
    val assetDir: File = listOf("src/main/assets", "app/src/main/assets").map { File(it) }.first { it.isDirectory }

    val reader = CurriculumAssetReader { path -> File(assetDir, path).inputStream() }

    fun french(): CurriculumPack = CurriculumPackLoader.loadAsset(reader, "fr-education-nationale.json")

    /** Reads the real prompt files, so a test breaks when a placeholder is renamed. */
    val prompts = object : PromptLoader {
        override fun load(name: String) = Prompt(name, File(assetDir, "prompts/$name.txt").readText().trim())
    }

    fun packJson(id: String = "tutor-maths", kind: String? = null, skills: String = """{"id":"a","subject":"s","level":"l1","title":{"en":"A"}}""") =
        """{"meta":{"note":"n","source":"tutor","attribution":"tutor"${kind?.let { ""","kind":"$it"""" } ?: ""}},"id":"$id","schemaVersion":1,
            "country":"GB","language":"en","name":{"en":"Tutor maths"},"levels":[{"id":"l1","label":"L1","order":1}],
            "subjects":[{"id":"s","title":{"en":"S"}}],"skills":[$skills]}"""
}
