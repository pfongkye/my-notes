package dev.pfongkye.ideas.learn.curriculum

/** Why an edit was refused. The UI maps each to a string. */
enum class EditError {
    BLANK_TITLE,
    UNKNOWN_SKILL,
    UNKNOWN_SUBJECT,
    UNKNOWN_LEVEL,

    /** The link would make a skill need itself, or a skill a child of its own descendant. */
    CYCLE,
    SELF_LINK,
    ALREADY_LINKED,
    OTHER_SUBJECT,
    LEVEL_RANGE,
    NO_SUBJECT,
}

/** The result of one edit. [id] is the new skill, subject or level id for the add operations. */
data class EditOutcome(val error: EditError? = null, val id: String? = null) {
    val ok: Boolean get() = error == null
}

/** What [CurriculumEditor.approve] gives back. */
sealed interface Approval {
    /** The flat skill list for the database layer, the same as [CurriculumPack.flatten] of the accepted tree. */
    data class Approved(val skills: List<FlatSkill>) : Approval

    /** The tree has [problems] (one message each) or no skill is left. Nothing was created. */
    data class Invalid(val problems: List<String>) : Approval
}

/**
 * The state holder of the draft review screen. Pure Kotlin: no Android type, no database. Every successful edit
 * replaces [draft] with a new value and can be undone. A refused edit changes nothing and is not in the history.
 *
 * [levelId] is the level whose skills [approve] returns. The draft is only turned into skills by [approve].
 */
class CurriculumEditor(initial: CurriculumDraft, val levelId: String = initial.levels.minByOrNull { it.order }?.id.orEmpty()) {
    var draft: CurriculumDraft = initial
        private set

    private val undoStack = ArrayDeque<CurriculumDraft>()
    private val redoStack = ArrayDeque<CurriculumDraft>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun undo(): Boolean {
        val prev = undoStack.removeLastOrNull() ?: return false
        redoStack.addLast(draft)
        draft = prev
        return true
    }

    fun redo(): Boolean {
        val next = redoStack.removeLastOrNull() ?: return false
        undoStack.addLast(draft)
        draft = next
        return true
    }

    private fun commit(next: CurriculumDraft, id: String? = null): EditOutcome {
        if (next == draft) return EditOutcome(id = id)
        undoStack.addLast(draft)
        if (undoStack.size > MAX_HISTORY) undoStack.removeFirst()
        redoStack.clear()
        draft = next
        return EditOutcome(id = id)
    }

    private fun refuse(e: EditError) = EditOutcome(error = e)

    private fun titles(title: String): Map<String, String> = mapOf(draft.language to title.trim())

    private fun uniqueId(base: String, taken: Set<String>): String {
        if (base !in taken) return base
        var n = 2
        while ("$base-$n" in taken) n++
        return "$base-$n"
    }

    fun addSubject(title: String): EditOutcome {
        if (title.isBlank()) return refuse(EditError.BLANK_TITLE)
        val id = uniqueId(CurriculumDraft.slug(title, "subject"), draft.subjects.map { it.id }.toSet())
        return commit(draft.copy(subjects = draft.subjects + CurriculumSubject(id, titles(title))), id)
    }

    fun addLevel(label: String): EditOutcome {
        if (label.isBlank()) return refuse(EditError.BLANK_TITLE)
        val id = uniqueId(CurriculumDraft.slug(label, "level"), draft.levels.map { it.id }.toSet())
        val order = (draft.levels.maxOfOrNull { it.order } ?: 0) + 1
        return commit(draft.copy(levels = draft.levels + CurriculumLevel(id, label.trim(), null, null, order)), id)
    }

    /**
     * Adds a skill. With a [parentId] the skill takes the subject of its parent. Without one it goes in [subjectId],
     * or in the first subject. It starts at the editor level.
     */
    fun addSkill(title: String, parentId: String? = null, subjectId: String? = null): EditOutcome {
        if (title.isBlank()) return refuse(EditError.BLANK_TITLE)
        val parent = parentId?.let { draft.skill(it) ?: return refuse(EditError.UNKNOWN_SKILL) }
        val subject = parent?.subjectId ?: subjectId ?: draft.subjects.firstOrNull()?.id ?: return refuse(EditError.NO_SUBJECT)
        if (draft.subjects.none { it.id == subject }) return refuse(EditError.UNKNOWN_SUBJECT)
        val level = parent?.levelFrom ?: levelId.takeIf { l -> draft.levels.any { it.id == l } } ?: draft.levels.firstOrNull()?.id
            ?: return refuse(EditError.UNKNOWN_LEVEL)
        val id = uniqueId("$subject.${CurriculumDraft.slug(title, "skill")}", draft.skills.map { it.id }.toSet())
        val skill = CurriculumSkill(id, subject, parent?.id, level, parent?.levelTo ?: level, titles(title), emptyList(), emptyList(), emptyList())
        return commit(draft.copy(skills = draft.skills + skill), id)
    }

    /** Sets the title in the pack language. Titles in other languages are dropped because they no longer match. */
    fun rename(id: String, title: String): EditOutcome {
        if (title.isBlank()) return refuse(EditError.BLANK_TITLE)
        return update(id) { it.copy(titles = titles(title)) }
    }

    /** Moves a skill under [newParentId], or to the top of its subject when null. The parent must be in the same subject. */
    fun move(id: String, newParentId: String?): EditOutcome {
        val s = draft.skill(id) ?: return refuse(EditError.UNKNOWN_SKILL)
        if (newParentId != null) {
            val p = draft.skill(newParentId) ?: return refuse(EditError.UNKNOWN_SKILL)
            if (p.subjectId != s.subjectId) return refuse(EditError.OTHER_SUBJECT)
            if (newParentId in draft.subtreeIds(id)) return refuse(EditError.CYCLE)
        }
        return update(id) { it.copy(parentId = newParentId) }
    }

    /** Deletes the skill and the skills below it. Links to them are removed from the other skills. */
    fun delete(id: String): EditOutcome {
        if (draft.skill(id) == null) return refuse(EditError.UNKNOWN_SKILL)
        val gone = draft.subtreeIds(id)
        val left = draft.skills.filter { it.id !in gone }.map { it.copy(prerequisites = it.prerequisites - gone) }
        return commit(draft.copy(skills = left, rejected = draft.rejected - gone))
    }

    /** Adds [prerequisiteId] to the prerequisites of [id]. Refused when it would close a loop. */
    fun addPrerequisite(id: String, prerequisiteId: String): EditOutcome {
        val s = draft.skill(id) ?: return refuse(EditError.UNKNOWN_SKILL)
        draft.skill(prerequisiteId) ?: return refuse(EditError.UNKNOWN_SKILL)
        if (id == prerequisiteId) return refuse(EditError.SELF_LINK)
        if (prerequisiteId in s.prerequisites) return refuse(EditError.ALREADY_LINKED)
        if (needs(prerequisiteId, id)) return refuse(EditError.CYCLE)
        return update(id) { it.copy(prerequisites = it.prerequisites + prerequisiteId) }
    }

    fun removePrerequisite(id: String, prerequisiteId: String): EditOutcome =
        update(id) { it.copy(prerequisites = it.prerequisites - prerequisiteId) }

    /** True when [from] needs [target], directly or through other prerequisites. */
    private fun needs(from: String, target: String): Boolean {
        val seen = HashSet<String>()
        fun walk(n: String): Boolean {
            if (n == target) return true
            if (!seen.add(n)) return false
            return draft.skill(n)?.prerequisites.orEmpty().any { walk(it) }
        }
        return walk(from)
    }

    /** Sets the level range of the skill, from [from] to [to] (default the same level). */
    fun setLevel(id: String, from: String, to: String = from): EditOutcome {
        val a = draft.levels.firstOrNull { it.id == from } ?: return refuse(EditError.UNKNOWN_LEVEL)
        val b = draft.levels.firstOrNull { it.id == to } ?: return refuse(EditError.UNKNOWN_LEVEL)
        if (a.order > b.order) return refuse(EditError.LEVEL_RANGE)
        return update(id) { it.copy(levelFrom = from, levelTo = to) }
    }

    fun setDifficulties(id: String, difficulties: List<Difficulty>): EditOutcome =
        update(id) { it.copy(difficulties = difficulties.distinct().sortedBy { d -> d.ordinal }) }

    /** Accepts or rejects one skill. Rejecting hides its children. Accepting also accepts the skills above it. */
    fun setAccepted(id: String, accepted: Boolean): EditOutcome {
        if (draft.skill(id) == null) return refuse(EditError.UNKNOWN_SKILL)
        val next = if (accepted) {
            val chain = generateSequence(id) { draft.skill(it)?.parentId }.take(draft.skills.size + 1).toSet()
            draft.rejected - chain
        } else {
            draft.rejected + id
        }
        return commit(draft.copy(rejected = next))
    }

    fun acceptAll(): EditOutcome = commit(draft.copy(rejected = emptySet()))

    /** The validation messages of the draft as it stands, for the review screen. */
    fun problems(): List<String> = draft.problems()

    /** The accepted tree as pack JSON, to share. [CurriculumPackImporter] accepts it again. */
    fun export(): String = draft.toJson()

    /**
     * Approval. Returns the flat skills of [level] (default [levelId]) when the accepted tree is a valid pack with at
     * least one skill. Nothing else creates skills.
     */
    fun approve(level: String = levelId): Approval {
        val problems = draft.problems()
        if (problems.isNotEmpty()) return Approval.Invalid(problems)
        val pack = draft.toPack()
        val flat = try {
            pack.flatten(level)
        } catch (e: IllegalArgumentException) {
            return Approval.Invalid(listOf(e.message ?: "Unknown level '$level'"))
        }
        if (flat.isEmpty()) return Approval.Invalid(listOf("No skill is left to approve for level '$level'"))
        return Approval.Approved(flat)
    }

    private fun update(id: String, change: (CurriculumSkill) -> CurriculumSkill): EditOutcome {
        if (draft.skill(id) == null) return refuse(EditError.UNKNOWN_SKILL)
        return commit(draft.copy(skills = draft.skills.map { if (it.id == id) change(it) else it }))
    }

    companion object {
        const val MAX_HISTORY = 200
    }
}
