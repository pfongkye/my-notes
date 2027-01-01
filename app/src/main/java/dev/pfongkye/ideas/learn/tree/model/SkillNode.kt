package dev.pfongkye.ideas.learn.tree.model

/**
 * One skill in the learner's tree (in-memory model of the navigation UI, docs/learn.md section 2).
 * [mastery] and [decay] are 0..1, [level] is 0..5. A null [parentId] marks a domain.
 */
data class SkillNode(
    val id: String,
    val parentId: String?,
    val title: String,
    val mastery: Float,
    val dueCount: Int = 0,
    val decay: Float = 0f,
    val locked: Boolean = false,
    val level: Int = 0,
) {
    init {
        require(mastery in 0f..1f) { "mastery out of range: $mastery" }
        require(decay in 0f..1f) { "decay out of range: $decay" }
        require(level in 0..5) { "level out of range: $level" }
        require(dueCount >= 0) { "dueCount is negative" }
    }

    /** Reviews are overdue. */
    val overdue: Boolean get() = decay > 0f

    val masteryPercent: Int get() = (mastery * 100f + 0.5f).toInt()
}
