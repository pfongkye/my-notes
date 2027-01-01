package dev.pfongkye.ideas.learn.engine

/** Attempts and successes at one difficulty level. A success is any rating except Again. */
data class LevelStats(val attempts: Int, val successes: Int) {
    val successRate: Double get() = if (attempts == 0) 0.0 else successes.toDouble() / attempts
}

/** The profile setting of R32.3: the app picks the level, or the user fixes it. */
sealed interface DifficultySetting {
    data object Auto : DifficultySetting
    data class Fixed(val level: DifficultyLevel) : DifficultySetting
}

object DifficultyUnlock {
    /**
     * Highest unlocked level (R32.2). Recognition is always open. Level N+1 opens when level N is open,
     * has at least `UNLOCK_MIN_ATTEMPTS` attempts with a success rate of at least
     * `UNLOCK_SUCCESS_RATE[N]`, and [skillStabilityDays] reaches `UNLOCK_MIN_STABILITY_DAYS[N]`.
     */
    fun highestUnlocked(stats: Map<DifficultyLevel, LevelStats>, skillStabilityDays: Double): DifficultyLevel {
        var level = DifficultyLevel.Recognition
        for (n in 0 until DifficultyLevel.entries.size - 1) {
            val s = stats[DifficultyLevel.entries[n]] ?: break
            val open = s.attempts >= LearnTuning.UNLOCK_MIN_ATTEMPTS &&
                s.successRate >= LearnTuning.UNLOCK_SUCCESS_RATE[n] &&
                skillStabilityDays >= LearnTuning.UNLOCK_MIN_STABILITY_DAYS[n]
            if (!open) break
            level = DifficultyLevel.entries[n + 1]
        }
        return level
    }

    fun isUnlocked(level: DifficultyLevel, highestUnlocked: DifficultyLevel) = level <= highestUnlocked

    /** Auto uses the highest unlocked level. A fixed level is used as chosen (my choice: the user may go higher). */
    fun resolve(setting: DifficultySetting, highestUnlocked: DifficultyLevel): DifficultyLevel = when (setting) {
        DifficultySetting.Auto -> highestUnlocked
        is DifficultySetting.Fixed -> setting.level
    }

    /** Median stability in days of the reviewed cards of a skill, 0 when none. */
    fun skillStability(cards: List<CardSnapshot>): Double {
        val v = cards.filter { it.status == CardStatus.Accepted }.mapNotNull { it.memory.stability }.sorted()
        if (v.isEmpty()) return 0.0
        return if (v.size % 2 == 1) v[v.size / 2] else (v[v.size / 2 - 1] + v[v.size / 2]) / 2.0
    }
}
