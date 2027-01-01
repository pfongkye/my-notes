package dev.pfongkye.ideas.learn.engine

import dev.pfongkye.ideas.learn.srs.Rating

/** The confidence the user gives before the answer shows (R30.2). */
enum class Confidence { Low, Medium, High }

enum class CalibrationNote { Overconfident }

object Calibration {
    /** A review counts as a miss when the rating is Again. */
    fun isMiss(rating: Rating) = rating == Rating.Again

    /** A note after an overconfident miss (high confidence, wrong answer). Null otherwise. */
    fun note(confidence: Confidence, rating: Rating): CalibrationNote? =
        if (confidence == Confidence.High && isMiss(rating)) CalibrationNote.Overconfident else null
}
