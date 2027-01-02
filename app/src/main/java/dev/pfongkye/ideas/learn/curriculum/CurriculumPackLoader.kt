package dev.pfongkye.ideas.learn.curriculum

import java.io.InputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** A pack failed validation. [errors] has one precise message per problem found. */
class CurriculumPackException(val errors: List<String>) :
    IllegalArgumentException(errors.joinToString(separator = "\n"))

/** Reads a named file of pack assets. The Android adapter is [AssetManagerCurriculumReader]. */
fun interface CurriculumAssetReader {
    fun open(path: String): InputStream
}

/** Parses and validates curriculum packs. It knows nothing about a particular country. */
object CurriculumPackLoader {
    const val SUPPORTED_SCHEMA_VERSION = 1
    const val ASSET_DIR = "learn/curriculum"

    private val json = Json

    fun load(stream: InputStream): CurriculumPack = parse(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })

    fun loadAsset(reader: CurriculumAssetReader, fileName: String): CurriculumPack =
        reader.open("$ASSET_DIR/$fileName").use { load(it) }

    /** @throws CurriculumPackException when the pack is not valid. */
    fun parse(text: String): CurriculumPack {
        val root = try {
            json.parseToJsonElement(text) as? JsonObject
                ?: throw CurriculumPackException(listOf("The pack must be a JSON object"))
        } catch (e: kotlinx.serialization.SerializationException) {
            throw CurriculumPackException(listOf("Invalid JSON: ${e.message?.lineSequence()?.firstOrNull()}"))
        }
        val version = root["schemaVersion"]?.let { (it as? JsonPrimitive)?.intOrNull }
        if (version != SUPPORTED_SCHEMA_VERSION) {
            throw CurriculumPackException(
                listOf("Unsupported schema version ${root["schemaVersion"] ?: "(missing)"}, supported version is $SUPPORTED_SCHEMA_VERSION"),
            )
        }
        return Reader(root).read()
    }

    private class Reader(val root: JsonObject) {
        val errors = mutableListOf<String>()

        fun str(o: JsonObject, key: String, where: String, required: Boolean = true): String? {
            val v = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()
            if (v.isNullOrEmpty()) {
                if (required) errors += "$where: missing '$key'"
                return null
            }
            return v
        }

        fun titles(o: JsonObject, key: String, where: String): Map<String, String> {
            val obj = o[key] as? JsonObject
            if (obj == null) {
                errors += "$where: missing '$key'"
                return emptyMap()
            }
            return obj.mapNotNull { (lang, v) ->
                (v as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { lang to it }
            }.toMap()
        }

        fun list(o: JsonObject, key: String, where: String, required: Boolean = true): List<JsonElement> {
            val a = o[key] as? JsonArray
            if (a == null && required) errors += "$where: missing '$key' list"
            return a?.toList().orEmpty()
        }

        fun strings(o: JsonObject, key: String, where: String): List<String> =
            list(o, key, where, required = false).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

        fun read(): CurriculumPack {
            val id = str(root, "id", "Pack")
            val language = str(root, "language", "Pack")
            val country = str(root, "country", "Pack")
            val names = titles(root, "name", "Pack")
            if (language != null && language !in names) errors += "Pack: missing name in pack language '$language'"

            val metaObj = root["meta"] as? JsonObject
            val meta = if (metaObj == null) {
                errors += "Pack: missing 'meta'"
                PackMeta("", "", "", null)
            } else {
                PackMeta(
                    note = str(metaObj, "note", "meta").orEmpty(),
                    source = str(metaObj, "source", "meta").orEmpty(),
                    attribution = str(metaObj, "attribution", "meta").orEmpty(),
                    reviewStatus = str(metaObj, "reviewStatus", "meta", required = false),
                    kind = str(metaObj, "kind", "meta", required = false),
                )
            }

            val levels = mutableListOf<CurriculumLevel>()
            for ((i, e) in list(root, "levels", "Pack").withIndex()) {
                val o = e as? JsonObject ?: run { errors += "Level #$i is not an object"; continue }
                val lid = str(o, "id", "Level #$i") ?: continue
                val label = str(o, "label", "Level '$lid'") ?: lid
                val order = (o["order"] as? JsonPrimitive)?.intOrNull
                if (order == null) errors += "Level '$lid': missing integer 'order'"
                if (levels.any { it.id == lid }) errors += "Duplicate level id '$lid'"
                levels += CurriculumLevel(
                    lid, label, str(o, "stage", "Level '$lid'", required = false),
                    (o["cycle"] as? JsonPrimitive)?.intOrNull, order ?: (i + 1),
                )
            }
            val levelById = levels.associateBy { it.id }

            val subjects = mutableListOf<CurriculumSubject>()
            for ((i, e) in list(root, "subjects", "Pack").withIndex()) {
                val o = e as? JsonObject ?: run { errors += "Subject #$i is not an object"; continue }
                val sid = str(o, "id", "Subject #$i") ?: continue
                if (subjects.any { it.id == sid }) errors += "Duplicate subject id '$sid'"
                val t = titles(o, "title", "Subject '$sid'")
                if (language != null && language !in t) errors += "Subject '$sid': missing title in pack language '$language'"
                subjects += CurriculumSubject(sid, t)
            }
            val subjectIds = subjects.map { it.id }.toSet()

            val skills = mutableListOf<CurriculumSkill>()
            val seen = HashSet<String>()
            for ((i, e) in list(root, "skills", "Pack").withIndex()) {
                val o = e as? JsonObject ?: run { errors += "Skill #$i is not an object"; continue }
                val sid = str(o, "id", "Skill #$i") ?: continue
                val where = "Skill '$sid'"
                if (!seen.add(sid)) errors += "Duplicate skill id '$sid'"
                val subject = str(o, "subject", where)
                if (subject != null && subject !in subjectIds) errors += "$where: unknown subject '$subject'"
                val from = str(o, "level", where)
                val to = str(o, "levelTo", where, required = false) ?: from
                for (l in listOfNotNull(from, to).distinct()) {
                    if (l !in levelById) errors += "$where: unknown level '$l'"
                }
                if (from in levelById && to in levelById && levelById.getValue(from!!).order > levelById.getValue(to!!).order) {
                    errors += "$where: level range is reversed ('$from' after '$to')"
                }
                val t = titles(o, "title", where)
                if (language != null && language !in t) errors += "$where: missing title in pack language '$language'"
                val diffs = strings(o, "difficulty", where).mapNotNull {
                    Difficulty.fromKey(it) ?: run { errors += "$where: unknown difficulty '$it'"; null }
                }
                skills += CurriculumSkill(
                    id = sid,
                    subjectId = subject.orEmpty(),
                    parentId = str(o, "parent", where, required = false),
                    levelFrom = from.orEmpty(),
                    levelTo = to.orEmpty(),
                    titles = t,
                    prerequisites = strings(o, "prerequisites", where),
                    difficulties = diffs,
                    tags = strings(o, "tags", where),
                )
            }

            checkLinks(skills)
            if (errors.isNotEmpty()) throw CurriculumPackException(errors.toList())
            return CurriculumPack(
                id = id!!, schemaVersion = SUPPORTED_SCHEMA_VERSION, country = country!!, language = language!!,
                names = names, meta = meta, levels = levels, subjects = subjects, skills = skills,
            )
        }

        fun checkLinks(skills: List<CurriculumSkill>) {
            val byId = LinkedHashMap<String, CurriculumSkill>()
            skills.forEach { byId.putIfAbsent(it.id, it) }
            for (s in skills) {
                val parent = s.parentId
                if (parent != null) {
                    val p = byId[parent]
                    if (p == null) errors += "Skill '${s.id}': unknown parent '$parent'"
                    else if (p.subjectId != s.subjectId) errors += "Skill '${s.id}': parent '$parent' is in another subject"
                }
                for (pre in s.prerequisites) {
                    if (pre !in byId) errors += "Skill '${s.id}': missing prerequisite '$pre'"
                }
            }
            findCycles(byId.keys, { byId.getValue(it).prerequisites.filter { p -> p in byId } }, "Prerequisite cycle")
            findCycles(byId.keys, { listOfNotNull(byId.getValue(it).parentId?.takeIf { p -> p in byId }) }, "Parent cycle")
        }

        /** Reports each cycle once, as a path such as a -> b -> a. */
        fun findCycles(ids: Collection<String>, next: (String) -> List<String>, label: String) {
            val state = HashMap<String, Int>() // 1 in progress, 2 done
            val path = ArrayList<String>()
            fun visit(n: String) {
                state[n] = 1
                path += n
                for (m in next(n)) {
                    when (state[m]) {
                        1 -> errors += "$label: " + (path.subList(path.indexOf(m), path.size) + m).joinToString(" -> ")
                        null -> visit(m)
                    }
                }
                path.removeAt(path.size - 1)
                state[n] = 2
            }
            ids.forEach { if (state[it] == null) visit(it) }
        }
    }
}
