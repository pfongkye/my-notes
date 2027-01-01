package dev.pfongkye.ideas.learn.srs

/** The four review ratings of FSRS. [value] is the number used by the algorithm (1 to 4). */
enum class Rating(val value: Int) {
    Again(1),
    Hard(2),
    Good(3),
    Easy(4),
}
