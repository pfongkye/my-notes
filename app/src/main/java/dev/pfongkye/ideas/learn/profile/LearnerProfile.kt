package dev.pfongkye.ideas.learn.profile

import dev.pfongkye.ideas.learn.data.LearnerProfileEntity

enum class LearnerKind {
    ADULT,
    CHILD,
    ;

    companion object {
        fun fromName(name: String?): LearnerKind = entries.firstOrNull { it.name == name } ?: ADULT
    }
}

/** The language of the content a learner studies (learn.md section 5). The UI language is separate. */
enum class ContentLanguage(val tag: String) {
    FR("fr"),
    EN("en"),
    ;

    companion object {
        fun fromName(name: String?): ContentLanguage = entries.firstOrNull { it.name == name } ?: FR
    }
}

/**
 * The built-in avatars: a colour behind the initials of the name. A set of colours needs no image assets and renders the
 * same everywhere. [argb] is the background. White initials stay readable on all of them.
 */
enum class LearnAvatar(val argb: Long) {
    BLUE(0xFF1E5AA8),
    GREEN(0xFF2E7D32),
    ORANGE(0xFFB85C00),
    PURPLE(0xFF6A3FA0),
    TEAL(0xFF00796B),
    RED(0xFFB3261E),
    ;

    companion object {
        fun fromName(name: String?): LearnAvatar = entries.firstOrNull { it.name == name } ?: BLUE

        /** Up to two initials of [name], upper case. "?" for a blank name. */
        fun initials(name: String): String {
            val letters = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).map { it.first().uppercaseChar() }
            return if (letters.isEmpty()) "?" else letters.joinToString("")
        }
    }
}

data class LearnerProfile(
    val id: String,
    val name: String,
    val avatar: LearnAvatar,
    val kind: LearnerKind,
    /** School grade as text, for example "CM2" or "Year 5". Free text until the curriculum systems exist. */
    val level: String,
    val contentLanguage: ContentLanguage,
    val createdAt: Long,
)

internal fun LearnerProfileEntity.toModel() = LearnerProfile(
    id = id,
    name = name,
    avatar = LearnAvatar.fromName(avatar),
    kind = LearnerKind.fromName(kind),
    level = level,
    contentLanguage = ContentLanguage.fromName(contentLanguage),
    createdAt = createdAt,
)
