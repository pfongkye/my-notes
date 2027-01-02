package dev.pfongkye.ideas.learn.curriculum

/** How deep a skill is usually practised. Order follows the Learn spec (docs/learn.md section 7). */
enum class Difficulty(val key: String) {
    RECOGNITION("recognition"),
    RECALL("recall"),
    APPLY("apply"),
    TRANSFER("transfer");

    companion object {
        fun fromKey(key: String): Difficulty? = entries.firstOrNull { it.key == key }
    }
}

/**
 * Where the pack structure comes from. The bundled French pack says "project-written". [kind] is optional: the bundled
 * examples use [KIND_INDICATIVE_EXAMPLE], a pack of a user or tutor has none.
 */
data class PackMeta(
    val note: String,
    val source: String,
    val attribution: String,
    val reviewStatus: String?,
    val kind: String? = null,
) {
    /** True when the pack says it is only an example. The UI shows the "Indicative example" label for it. */
    val isIndicativeExample: Boolean get() = kind == KIND_INDICATIVE_EXAMPLE

    companion object {
        const val KIND_INDICATIVE_EXAMPLE = "indicative-example"
    }
}

/** A grade. [order] sorts levels inside the pack. [cycle] is null where the system has no cycles. */
data class CurriculumLevel(
    val id: String,
    val label: String,
    val stage: String?,
    val cycle: Int?,
    val order: Int,
)

/** A domain that groups skills. Titles are keyed by language code. */
data class CurriculumSubject(val id: String, val titles: Map<String, String>)

/**
 * A chapter-sized skill. It applies to the levels from [levelFrom] to [levelTo] (ids, both inclusive).
 * [parentId] is a grouping skill of the same subject. [prerequisites] are skills to know first.
 */
data class CurriculumSkill(
    val id: String,
    val subjectId: String,
    val parentId: String?,
    val levelFrom: String,
    val levelTo: String,
    val titles: Map<String, String>,
    val prerequisites: List<String>,
    val difficulties: List<Difficulty>,
    val tags: List<String>,
)

/** A validated, immutable curriculum pack. Build one with [CurriculumPackLoader]. */
class CurriculumPack internal constructor(
    val id: String,
    val schemaVersion: Int,
    val country: String,
    val language: String,
    val names: Map<String, String>,
    val meta: PackMeta,
    levels: List<CurriculumLevel>,
    subjects: List<CurriculumSubject>,
    skills: List<CurriculumSkill>,
) {
    val levels: List<CurriculumLevel> = levels.toList()
    val subjects: List<CurriculumSubject> = subjects.toList()
    val skills: List<CurriculumSkill> = skills.toList()

    private val skillsById = this.skills.associateBy { it.id }
    private val levelsById = this.levels.associateBy { it.id }

    fun skill(id: String): CurriculumSkill? = skillsById[id]

    /** Finds a level by id or by label ("5e"), ignoring case. */
    fun findLevel(idOrLabel: String): CurriculumLevel? =
        levelsById[idOrLabel]
            ?: levels.firstOrNull { it.id.equals(idOrLabel, ignoreCase = true) || it.label.equals(idOrLabel, ignoreCase = true) }

    /** Title in [lang], falling back to the pack language, then English. */
    fun titleOf(skill: CurriculumSkill, lang: String): String =
        skill.titles[lang] ?: skill.titles[language] ?: skill.titles["en"] ?: skill.id

    /**
     * The skills of the chosen level and subjects as a flat list for the database layer.
     * [subjectIds] empty means all subjects. Parents come before their children, the rest keeps pack order.
     * Links to skills outside the selection are not dropped silently: a parent outside becomes null and
     * prerequisites outside go to [FlatSkill.outsidePrerequisiteIds].
     * Throws [IllegalArgumentException] for an unknown level or subject.
     */
    fun flatten(levelIdOrLabel: String, subjectIds: Set<String> = emptySet()): List<FlatSkill> {
        val level = requireNotNull(findLevel(levelIdOrLabel)) { "Unknown level '$levelIdOrLabel' in pack '$id'" }
        val knownSubjects = subjects.map { it.id }.toSet()
        val unknown = subjectIds - knownSubjects
        require(unknown.isEmpty()) { "Unknown subject(s) ${unknown.sorted()} in pack '$id'" }
        val chosen = skills.filter { s ->
            (subjectIds.isEmpty() || s.subjectId in subjectIds) &&
                levelsById.getValue(s.levelFrom).order <= level.order &&
                level.order <= levelsById.getValue(s.levelTo).order
        }
        val chosenIds = chosen.map { it.id }.toSet()
        val byId = chosen.associateBy { it.id }
        val out = ArrayList<FlatSkill>(chosen.size)
        val done = HashSet<String>()
        fun emit(s: CurriculumSkill) {
            if (!done.add(s.id)) return
            val parent = s.parentId?.takeIf { it in chosenIds }
            if (parent != null) emit(byId.getValue(parent))
            out += FlatSkill(
                id = s.id,
                subjectId = s.subjectId,
                parentId = parent,
                title = s.titles[language] ?: s.id,
                titleEn = s.titles["en"],
                levelId = level.id,
                prerequisiteIds = s.prerequisites.filter { it in chosenIds },
                outsidePrerequisiteIds = s.prerequisites.filter { it !in chosenIds },
                difficulties = s.difficulties,
                tags = s.tags,
            )
        }
        chosen.forEach { emit(it) }
        return out
    }
}

/** One skill of a chosen level, ready to insert. It does not depend on any database type. */
data class FlatSkill(
    val id: String,
    val subjectId: String,
    val parentId: String?,
    val title: String,
    val titleEn: String?,
    val levelId: String,
    val prerequisiteIds: List<String>,
    val outsidePrerequisiteIds: List<String>,
    val difficulties: List<Difficulty>,
    val tags: List<String>,
)
