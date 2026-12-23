package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.ai.RawFill
import java.text.Normalizer
import java.util.Locale

/**
 * Checks what a model says to fill against what the user actually said. Pure. A small model invents, so nothing it
 * returns reaches the form unchecked:
 *
 * - an id that is not a target is rejected, and so is an id given twice with different values (two entries with the
 *   same value count once);
 * - a value must appear in the transcript, ignoring case, accents and punctuation, or be a normalisation of something in
 *   it: a spoken date or number written in digits (see [SpokenNumbers]), digits split in groups, a spoken e-mail address;
 * - a choice must be one of the options of the target, and said in the transcript;
 * - a value that is not in the transcript but is plausible (all its words were said in another order, or it shares
 *   words with the quote and the quote is in the transcript) is kept as [Status.NEEDS_CHECK], shown as "à vérifier";
 * - anything else is dropped as invented.
 */
object FillValidator {
    enum class Status { OK, NEEDS_CHECK }

    enum class Reason { UNKNOWN_ID, DUPLICATE_ID, EMPTY_VALUE, NOT_AN_OPTION, NOT_IN_TRANSCRIPT }

    /** A fill that may be shown. [option] is the index in [FillTarget.options] for a choice. */
    data class Fill(
        val target: FillTarget,
        val value: String,
        val quote: String,
        val status: Status,
        val option: Int? = null,
    )

    /** An entry that was dropped. It carries no value, so a log of it holds no content. */
    data class Rejection(val targetId: String, val reason: Reason)

    data class Result(val fills: List<Fill>, val rejected: List<Rejection>)

    fun validate(transcript: String, targets: List<FillTarget>, raw: List<RawFill>, language: String? = null): Result {
        val byId = targets.associateBy { it.id }
        val evidence = Evidence(transcript, language)
        val fills = mutableListOf<Fill>()
        val rejected = mutableListOf<Rejection>()
        val known = mutableListOf<RawFill>()
        for (r in raw) {
            if (r.targetId.trim() in byId) known += r.copy(targetId = r.targetId.trim()) else rejected += Rejection(r.targetId, Reason.UNKNOWN_ID)
        }
        for ((id, entries) in known.groupBy { it.targetId }) {
            val distinct = entries.map { fold(it.value) }.distinct()
            if (distinct.size > 1) {
                rejected += Rejection(id, Reason.DUPLICATE_ID)
                continue
            }
            val target = byId.getValue(id)
            when (val verdict = check(target, entries.first(), evidence)) {
                is Verdict.Accepted -> fills += Fill(target, verdict.value, verdict.quote, verdict.status, verdict.option)
                is Verdict.Rejected -> rejected += Rejection(id, verdict.reason)
            }
        }
        // Keep the order of the targets.
        val order = targets.withIndex().associate { it.value.id to it.index }
        return Result(fills.sortedBy { order[it.target.id] }, rejected)
    }

    private sealed interface Verdict {
        class Accepted(val value: String, val quote: String, val status: Status, val option: Int? = null) : Verdict
        class Rejected(val reason: Reason) : Verdict
    }

    private fun check(target: FillTarget, raw: RawFill, evidence: Evidence): Verdict {
        val value = raw.value.trim()
        if (value.isEmpty() || fold(value).isEmpty()) return Verdict.Rejected(Reason.EMPTY_VALUE)
        val quote = raw.quote.trim().takeIf { evidence.contains(it) }.orEmpty()
        return if (target.kind == TargetKind.TEXT) checkText(value, quote, evidence) else checkChoice(target, value, quote, evidence)
    }

    private fun checkText(value: String, quote: String, evidence: Evidence): Verdict {
        if (evidence.supports(value)) return Verdict.Accepted(value, quote, Status.OK)
        val words = words(value)
        // Same words in another order, or with some word of it spelt differently: plausible, not verified.
        if (words.isNotEmpty() && words.all { it in evidence.words }) return Verdict.Accepted(value, quote, Status.NEEDS_CHECK)
        if (quote.isNotEmpty() && fold(quote).length >= 3 && words.any { it in words(quote) }) {
            return Verdict.Accepted(value, quote, Status.NEEDS_CHECK)
        }
        return Verdict.Rejected(Reason.NOT_IN_TRANSCRIPT)
    }

    private fun checkChoice(target: FillTarget, value: String, quote: String, evidence: Evidence): Verdict {
        val index = target.options.indexOfFirst { fold(it.label) == fold(value) }
        if (index < 0) return Verdict.Rejected(Reason.NOT_AN_OPTION)
        val label = target.options[index].label
        if (evidence.mentionsOption(label)) return Verdict.Accepted(label, quote, Status.OK, index)
        if (quote.isNotEmpty() && quoteRelates(quote, label)) return Verdict.Accepted(label, quote, Status.NEEDS_CHECK, index)
        return Verdict.Rejected(Reason.NOT_IN_TRANSCRIPT)
    }

    /** The quote shares a word, or the first four letters of a word, with the option label: it can be what the option was taken from. */
    private fun quoteRelates(quote: String, label: String): Boolean {
        val said = words(quote)
        return words(label).any { p -> said.any { w -> w == p || (p.length >= 4 && w.length >= 4 && w.take(4) == p.take(4)) } }
    }

    /** What the user said, in the forms a value may be compared with. */
    private class Evidence(transcript: String, language: String?) {
        private val raw = fold(transcript)
        private val normalised = fold(SpokenNumbers.normalise(transcript, language))
        private val spokenAddress = squeeze(spokenPunctuation(SpokenNumbers.normalise(transcript, language)))
        private val digitRuns: List<String> = Regex("\\d+").findAll(SpokenNumbers.normalise(transcript, language)).map { it.value }.toList()
        val words: Set<String> = (words(transcript) + words(SpokenNumbers.normalise(transcript, language))).toSet()

        fun contains(text: String): Boolean = ((" $raw ").contains(" ${fold(text)} ") || (" $normalised ").contains(" ${fold(text)} ")) && fold(text).isNotEmpty()

        fun supports(value: String): Boolean {
            val folded = fold(value)
            if (folded.isEmpty()) return false
            if (" $raw ".contains(" $folded ") || " $normalised ".contains(" $folded ")) return true
            if (value.contains('@') && spokenAddress.contains(squeeze(value))) return true
            if (value.all { it.isDigit() || it in " .-/+()" } && value.any { it.isDigit() }) return digitTokensEqual(value.filter { it.isDigit() })
            return false
        }

        /** The digits equal the digit runs of the transcript, taken one after the other (06 12 34 56 78 is 06, 12, 34, 56, 78). */
        private fun digitTokensEqual(digits: String): Boolean {
            for (start in digitRuns.indices) {
                val joined = StringBuilder()
                for (end in start until digitRuns.size) {
                    joined.append(digitRuns[end])
                    if (joined.length > digits.length) break
                    if (joined.toString() == digits) return true
                }
            }
            return false
        }

        /** An option is said when its words are, allowing a different ending (fille, filles; général, générale). */
        fun mentionsOption(label: String): Boolean {
            val parts = words(label)
            if (parts.isEmpty()) return false
            if (" $raw ".contains(" ${fold(label)} ")) return true
            return parts.all { p -> words.any { w -> w == p || (p.length >= 4 && w.length >= 4 && (w.startsWith(p) || p.startsWith(w))) } }
        }
    }

    /** Lower case, no accents, anything but letters and digits is a space, spaces collapsed. */
    internal fun fold(text: String): String {
        val stripped = Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return stripped.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    }

    private fun words(text: String): List<String> = fold(text).split(' ').filter { it.isNotEmpty() }

    /** "dupont arobase gmail point com" to "dupont@gmail.com" (spaces are removed by [squeeze]). */
    private fun spokenPunctuation(text: String): String {
        var t = " " + Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT) + " "
        t = t.replace(Regex("\\s(arobase|arobas|at)\\s"), " @ ")
        t = t.replace(Regex("\\s(point|dot)\\s"), " . ")
        t = t.replace(Regex("\\s(tiret bas|underscore)\\s"), " _ ")
        t = t.replace(Regex("\\s(tiret|moins|dash)\\s"), " - ")
        return t
    }

    private fun squeeze(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT).replace(Regex("\\s+"), "")
}
