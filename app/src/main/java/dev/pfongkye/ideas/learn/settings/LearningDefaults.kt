package dev.pfongkye.ideas.learn.settings

import dev.pfongkye.ideas.learn.profile.LearnerKind

/** Who reviews the cards a model generated before they enter review sessions. */
enum class GeneratedCardsReview { OWNER, PARENT }

/**
 * The learning defaults of a profile (learn.md section 6, R28, R23.4). They are written to `learn_settings` when the
 * profile is created and can be changed per profile afterwards. The scheduler and the session builder that read them
 * come in later steps.
 */
data class LearningDefaults(
    /** Target retention in percent. */
    val targetRetentionPercent: Int,
    val newCardsPerDay: Int,
    val maxReviewsPerDay: Int,
    val sessionMinutes: Int,
    /** How many sibling skills a session mixes. */
    val interleavingMix: Int,
    val quizSize: Int,
    /** "Auto" is the only difficulty mode in the spec. */
    val difficultyAuto: Boolean,
    val generatedCardsReview: GeneratedCardsReview,
    val remindersEnabled: Boolean,
    val streakFreezePerWeek: Int,
    /** Child profile behaviour (R23.4). */
    val simplerExplanations: Boolean,
    val urlImportAllowed: Boolean,
    /** Daily time cap in minutes, 0 for none. */
    val dailyTimeCapMinutes: Int,
    /** Interleaving on or off (R31.3). [interleavingMix] is used only while it is on. */
    val interleavingEnabled: Boolean = true,
    /** The level used when [difficultyAuto] is false, 1 (Recognition) to 4 (Transfer). */
    val fixedDifficultyLevel: Int = 1,
    /** Puts the hardest skill first in a session (R46.1). On for adults. */
    val hardFirst: Boolean = false,
) {
    /** The fields whose value is outside its allowed range. Empty means the values can be saved. */
    fun invalidFields(): List<DefaultsField> = DefaultsField.entries.filter { !it.accepts(it.valueOf(this)) }

    fun toRows(): Map<String, String> = mapOf(
        K_RETENTION to targetRetentionPercent.toString(),
        K_NEW to newCardsPerDay.toString(),
        K_REVIEWS to maxReviewsPerDay.toString(),
        K_SESSION to sessionMinutes.toString(),
        K_MIX to interleavingMix.toString(),
        K_QUIZ to quizSize.toString(),
        K_AUTO to difficultyAuto.toString(),
        K_REVIEW to generatedCardsReview.name,
        K_REMINDERS to remindersEnabled.toString(),
        K_FREEZE to streakFreezePerWeek.toString(),
        K_SIMPLER to simplerExplanations.toString(),
        K_URL to urlImportAllowed.toString(),
        K_CAP to dailyTimeCapMinutes.toString(),
        K_INTERLEAVING to interleavingEnabled.toString(),
        K_LEVEL to fixedDifficultyLevel.toString(),
        K_HARD_FIRST to hardFirst.toString(),
    ).mapKeys { PREFIX + it.key }

    companion object {
        const val PREFIX = "default."
        private const val K_RETENTION = "target_retention_percent"
        private const val K_NEW = "new_cards_per_day"
        private const val K_REVIEWS = "max_reviews_per_day"
        private const val K_SESSION = "session_minutes"
        private const val K_MIX = "interleaving_mix"
        private const val K_QUIZ = "quiz_size"
        private const val K_AUTO = "difficulty_auto"
        private const val K_REVIEW = "generated_cards_review"
        private const val K_REMINDERS = "reminders_enabled"
        private const val K_FREEZE = "streak_freeze_per_week"
        private const val K_SIMPLER = "simpler_explanations"
        private const val K_URL = "url_import_allowed"
        private const val K_CAP = "daily_time_cap_minutes"
        private const val K_INTERLEAVING = "interleaving_enabled"
        private const val K_LEVEL = "fixed_difficulty_level"
        private const val K_HARD_FIRST = "hard_first"

        /**
         * The table of learn.md section 6. The child column adds what R23.4 lists: simpler explanations, a daily time
         * cap, no URL import, and cards reviewed by a parent. The spec gives no number for the daily cap. The user confirmed
         * 30 minutes for the child default (it is a default, not a fixed limit: it can be edited per profile).
         * Hard first is on for adults (R46.1) and off for children.
         */
        fun forKind(kind: LearnerKind): LearningDefaults = when (kind) {
            LearnerKind.ADULT -> LearningDefaults(
                targetRetentionPercent = 90, newCardsPerDay = 10, maxReviewsPerDay = 100, sessionMinutes = 25,
                interleavingMix = 3, quizSize = 10, difficultyAuto = true, generatedCardsReview = GeneratedCardsReview.OWNER,
                remindersEnabled = false, streakFreezePerWeek = 1, simplerExplanations = false, urlImportAllowed = true,
                dailyTimeCapMinutes = 0, hardFirst = true,
            )
            LearnerKind.CHILD -> LearningDefaults(
                targetRetentionPercent = 90, newCardsPerDay = 5, maxReviewsPerDay = 40, sessionMinutes = 15,
                interleavingMix = 2, quizSize = 8, difficultyAuto = true, generatedCardsReview = GeneratedCardsReview.PARENT,
                remindersEnabled = false, streakFreezePerWeek = 2, simplerExplanations = true, urlImportAllowed = false,
                dailyTimeCapMinutes = 30, hardFirst = false,
            )
        }

        /** Reads stored rows. A missing or unreadable value falls back to the default of [kind]. */
        fun from(rows: Map<String, String>, kind: LearnerKind): LearningDefaults {
            val d = forKind(kind)
            fun int(key: String, fallback: Int) = rows[PREFIX + key]?.toIntOrNull() ?: fallback
            fun bool(key: String, fallback: Boolean) = rows[PREFIX + key]?.toBooleanStrictOrNull() ?: fallback
            return LearningDefaults(
                targetRetentionPercent = int(K_RETENTION, d.targetRetentionPercent),
                newCardsPerDay = int(K_NEW, d.newCardsPerDay),
                maxReviewsPerDay = int(K_REVIEWS, d.maxReviewsPerDay),
                sessionMinutes = int(K_SESSION, d.sessionMinutes),
                interleavingMix = int(K_MIX, d.interleavingMix),
                quizSize = int(K_QUIZ, d.quizSize),
                difficultyAuto = bool(K_AUTO, d.difficultyAuto),
                generatedCardsReview = GeneratedCardsReview.entries.firstOrNull { it.name == rows[PREFIX + K_REVIEW] } ?: d.generatedCardsReview,
                remindersEnabled = bool(K_REMINDERS, d.remindersEnabled),
                streakFreezePerWeek = int(K_FREEZE, d.streakFreezePerWeek),
                simplerExplanations = bool(K_SIMPLER, d.simplerExplanations),
                urlImportAllowed = bool(K_URL, d.urlImportAllowed),
                dailyTimeCapMinutes = int(K_CAP, d.dailyTimeCapMinutes),
                interleavingEnabled = bool(K_INTERLEAVING, d.interleavingEnabled),
                fixedDifficultyLevel = int(K_LEVEL, d.fixedDifficultyLevel),
                hardFirst = bool(K_HARD_FIRST, d.hardFirst),
            )
        }
    }
}

/**
 * The numeric values of the defaults that the edit screen validates, with their allowed range. Ranges are my choice,
 * not from the spec: wide enough for a real plan, narrow enough to refuse a typo such as 9000 new cards. The mix size
 * follows the session builder (2 to 4 sibling skills, R31.1).
 */
enum class DefaultsField(val min: Int, val max: Int, private val read: (LearningDefaults) -> Int) {
    RETENTION(70, 99, { it.targetRetentionPercent }),
    NEW_CARDS(0, 200, { it.newCardsPerDay }),
    MAX_REVIEWS(1, 1000, { it.maxReviewsPerDay }),
    SESSION_MINUTES(5, 120, { it.sessionMinutes }),
    MIX(2, 4, { it.interleavingMix }),
    QUIZ_SIZE(3, 50, { it.quizSize }),
    FIXED_LEVEL(1, 4, { it.fixedDifficultyLevel }),
    STREAK_FREEZE(0, 7, { it.streakFreezePerWeek }),

    /** 0 means no cap. Any other value must be at least 5 minutes. */
    DAILY_CAP(5, 480, { it.dailyTimeCapMinutes }),
    ;

    fun valueOf(defaults: LearningDefaults): Int = read(defaults)

    fun accepts(value: Int): Boolean = value in min..max || (this == DAILY_CAP && value == 0)
}
