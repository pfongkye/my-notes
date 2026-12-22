package dev.pfongkye.ideas.ui

import android.content.Context
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.pipeline.Progress
import dev.pfongkye.ideas.ai.pipeline.ProgressStep
import dev.pfongkye.ideas.ai.pipeline.Where

/** A string resource and its numeric arguments. Pure, so it is tested without Android. */
data class ProgressLabel(val stepRes: Int, val numbers: List<Int>, val whereRes: Int)

fun progressLabel(progress: Progress): ProgressLabel {
    val (res, numbers) = when (val step = progress.step) {
        is ProgressStep.Transcribing ->
            if (step.total > 1) R.string.progress_transcribing_clip to listOf(step.clip, step.total)
            else R.string.progress_transcribing to emptyList()
        is ProgressStep.ReadingPage ->
            if (step.total > 1) R.string.progress_reading_page to listOf(step.page, step.total)
            else R.string.progress_reading to emptyList()
        ProgressStep.Diagram -> R.string.progress_diagram to emptyList()
        is ProgressStep.Condensing -> R.string.progress_condensing to listOf(step.chunk, step.total)
        ProgressStep.CreatingCard -> R.string.progress_creating_card to emptyList()
    }
    val where = if (progress.where == Where.DEVICE) R.string.progress_on_device else R.string.progress_in_cloud
    return ProgressLabel(res, numbers, where)
}

/** For example "Reading page 2/6 (on the phone)", in the language of the app. */
fun progressText(context: Context, progress: Progress): String {
    val label = progressLabel(progress)
    val step = context.getString(label.stepRes, *label.numbers.toTypedArray())
    return context.getString(R.string.progress_with_where, step, context.getString(label.whereRes))
}
