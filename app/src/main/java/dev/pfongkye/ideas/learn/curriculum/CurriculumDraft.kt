package dev.pfongkye.ideas.learn.curriculum

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A curriculum tree that is not created yet: what the AI proposed from a document, a copy of an example, an imported
 * pack or an empty start. It is a plain value, so every edit of [CurriculumEditor] makes a new one and undo is cheap.
 * Nothing in it touches a database.
 *
 * [rejected] holds skills the user rejected during review. A rejected skill hides its children too (see [accepted]).
 */
data class CurriculumDraft(
    val id: String,
    val country: String,
    val language: String,
    val names: Map<String, String>,
    val meta: PackMeta,
    val levels: List<CurriculumLevel>,
    val subjects: List<CurriculumSubject>,
    val skills: List<CurriculumSkill>,
    val rejected: Set<String> = emptySet(),
) {
    fun skill(id: String): CurriculumSkill? = skills.firstOrNull { it.id == id }

    fun childrenOf(id: String?): List<CurriculumSkill> = skills.filter { it.parentId == id }

    /** [id] and every skill below it. */
    fun subtreeIds(id: String): Set<String> {
        val out = LinkedHashSet<String>()
        fun walk(n: String) {
            if (out.add(n)) childrenOf(n).forEach { walk(it.id) }
        }
        walk(id)
        return out
    }

    /** False when the skill or one of its ancestors was rejected. */
    fun isAccepted(id: String): Boolean {
        var cur: String? = id
        val seen = HashSet<String>()
        while (cur != null && seen.add(cur)) {
            if (cur in rejected) return false
            cur = skill(cur)?.parentId
        }
        return true
    }

    /** The skills that survive review. Links to a rejected skill are dropped. */
    fun accepted(): List<CurriculumSkill> {
        val keep = skills.filter { isAccepted(it.id) }
        val hidden = skills.map { it.id }.filter { !isAccepted(it) }.toSet()
        return keep.map { it.copy(prerequisites = it.prerequisites.filter { p -> p !in hidden }) }
    }

    /** The pack JSON of the accepted skills. A tutor can share it and [CurriculumPackImporter] accepts it. */
    fun toJson(): String = PRETTY.encodeToString(JsonObject.serializer(), toJsonObject())

    /** Validates like an import does. One message per problem, empty when the draft is a valid pack. */
    fun problems(): List<String> = try {
        toPack()
        emptyList()
    } catch (e: CurriculumPackException) {
        e.errors
    }

    /** @throws CurriculumPackException with the same messages as an import. */
    fun toPack(): CurriculumPack = CurriculumPackLoader.parse(toJson())

    private fun toJsonObject(): JsonObject {
        fun map(m: Map<String, String>) = buildJsonObject { m.forEach { (k, v) -> put(k, v) } }
        fun strings(l: List<String>) = JsonArray(l.map { JsonPrimitive(it) })
        return buildJsonObject {
            put(
                "meta",
                buildJsonObject {
                    put("note", meta.note)
                    put("source", meta.source)
                    put("attribution", meta.attribution)
                    meta.reviewStatus?.let { put("reviewStatus", it) }
                    meta.kind?.let { put("kind", it) }
                },
            )
            put("id", id)
            put("schemaVersion", CurriculumPackLoader.SUPPORTED_SCHEMA_VERSION)
            put("country", country)
            put("language", language)
            put("name", map(names))
            put(
                "levels",
                JsonArray(
                    levels.map { l ->
                        buildJsonObject {
                            put("id", l.id)
                            put("label", l.label)
                            l.stage?.let { put("stage", it) }
                            l.cycle?.let { put("cycle", it) }
                            put("order", l.order)
                        }
                    },
                ),
            )
            put("subjects", JsonArray(subjects.map { s -> buildJsonObject { put("id", s.id); put("title", map(s.titles)) } }))
            put(
                "skills",
                JsonArray(
                    accepted().map { s ->
                        buildJsonObject {
                            put("id", s.id)
                            put("subject", s.subjectId)
                            s.parentId?.let { put("parent", it) }
                            put("level", s.levelFrom)
                            if (s.levelTo != s.levelFrom) put("levelTo", s.levelTo)
                            put("title", map(s.titles))
                            if (s.prerequisites.isNotEmpty()) put("prerequisites", strings(s.prerequisites))
                            if (s.difficulties.isNotEmpty()) put("difficulty", strings(s.difficulties.map { it.key }))
                            if (s.tags.isNotEmpty()) put("tags", strings(s.tags))
                        }
                    },
                ),
            )
        }
    }

    companion object {
        private val PRETTY = Json { prettyPrint = true }

        /** A draft with the content of [pack]. The meta and id are kept. */
        fun fromPack(pack: CurriculumPack): CurriculumDraft = CurriculumDraft(
            id = pack.id, country = pack.country, language = pack.language, names = pack.names, meta = pack.meta,
            levels = pack.levels, subjects = pack.subjects, skills = pack.skills,
        )

        /**
         * A copy of an example that the user can edit. The copy gets [newId] and a meta that says so: it is no longer an
         * indicative example, it is the user's own tree.
         */
        fun copyOf(pack: CurriculumPack, newId: String, note: String): CurriculumDraft = fromPack(pack).copy(
            id = newId,
            meta = PackMeta(note = note, source = "user-edited", attribution = "user", reviewStatus = null, kind = null),
        )

        /** No levels, no subjects and no skills, except the one [levelLabel] the tree starts with. */
        fun empty(id: String, name: String, language: String, levelLabel: String, country: String = UNKNOWN_COUNTRY): CurriculumDraft =
            CurriculumDraft(
                id = id, country = country, language = language, names = mapOf(language to name),
                meta = PackMeta("Created by hand by the user.", "user-created", "user", null),
                levels = listOf(CurriculumLevel(slug(levelLabel, "level"), levelLabel.trim().ifEmpty { "Level" }, null, null, 1)),
                subjects = emptyList(), skills = emptyList(),
            )

        /** Country code used when the user gives none. It is not a real country. */
        const val UNKNOWN_COUNTRY = "ZZ"

        /** A lower-case id made of letters, digits and dashes, or [fallback] when nothing is left. */
        fun slug(text: String, fallback: String): String {
            val s = java.text.Normalizer.normalize(text.lowercase().trim(), java.text.Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "")
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .take(40)
                .trim('-')
            return s.ifEmpty { fallback }
        }
    }
}
