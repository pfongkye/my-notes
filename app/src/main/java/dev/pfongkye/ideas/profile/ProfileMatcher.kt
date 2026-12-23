package dev.pfongkye.ideas.profile

import dev.pfongkye.ideas.pdf.voice.FillGeometry
import dev.pfongkye.ideas.pdf.voice.FillTarget
import dev.pfongkye.ideas.pdf.voice.ProfileSource
import dev.pfongkye.ideas.pdf.voice.ReviewItem
import dev.pfongkye.ideas.pdf.voice.SectionHeading
import dev.pfongkye.ideas.pdf.voice.TargetKind
import java.text.Normalizer

/**
 * Which people of the profile a form is filled for. [parentIds] is the order of the adults: the first one fills the left
 * column of a two-column block and the first block, and is the person "qui couvre l'enfant". [childId] is the child.
 */
data class ProfileChoice(val childId: String?, val parentIds: List<String>) {
    /** The two first adults in the other order, for "Inverser les parents". */
    fun swapped(): ProfileChoice = copy(parentIds = parentIds.reversed())

    companion object {
        /** The first child, and the adults: "me" first, then the partner, then others in the order of the profile. */
        fun default(profile: Profile): ProfileChoice = ProfileChoice(
            childId = profile.people.firstOrNull { it.type == PersonType.CHILD }?.id,
            parentIds = (profile.people.filter { it.type == PersonType.ME } + profile.people.filter { it.type == PersonType.PARTNER }).map { it.id },
        )
    }
}

/** One value the matcher proposes. [weak] values are shown "À vérifier" and start unticked. Holds a value: never log it. */
class ProfileProposal(
    val target: FillTarget,
    val personId: String,
    val fieldKey: String,
    val value: String,
    val option: Int?,
    val weak: Boolean,
    val source: ProfileSource,
) {
    override fun toString(): String = "ProfileProposal(target=${target.id}, field=$fieldKey, weak=$weak)"

    fun toReviewItem(): ReviewItem = ReviewItem(target, value, option, quote = "", flagged = weak, accepted = !weak, source = source)
}

/** [unmatched] are the targets left empty: nothing in the profile fits them. */
class ProfileMatch(val proposals: List<ProfileProposal>, val unmatched: List<FillTarget>) {
    fun reviewItems(): List<ReviewItem> = proposals.map { it.toReviewItem() }
}

/**
 * Fills the targets of a form from the saved details, with no model and no network. Pure.
 *
 * 1. A label is normalised (lower case, accents folded, punctuation and dotted leaders dropped, `N°` is "numéro",
 *    small words dropped) and compared with every synonym of every standard field. The score is the Dice overlap of the
 *    tokens, 1 for the same words. [STRONG] and above is a sure match, from [WEAK] to just under it a weak one
 *    ("À vérifier", unticked), below [WEAK] nothing. Two different fields with the same best score are a tie: nothing.
 *    The best field is chosen among the whole catalogue before the profile is looked at, so `Adresse employeur` never
 *    falls back to the home address when no employer address is saved.
 * 2. Words that say whose value it is (`de l'enfant`, `du responsable 2`, `de la personne qui couvre l'enfant`) are removed
 *    from the label and decide the person. Without them the section title decides (`1 - ENFANT`, `RESPONSABLES`), then the field.
 * 3. In the adults' blocks the same field comes several times (side by side or one block under the other): the first
 *    in reading order, left to right, is the first adult of [ProfileChoice.parentIds], the second is the second adult.
 * 4. Groups of boxes: sex (GARÇON / FILLE), scheme (GÉNÉRAL / MARITIME / MSA / AUTRES) and yes/no from the saved value.
 *
 * Values are copied and formatted, never made up. A target that already has a value is left alone.
 */
class ProfileMatcher(private val catalogue: StandardFields, private val english: Boolean = false) {
    private enum class Who { CHILD, COVERING, PARENT, PARENT_1, PARENT_2, ADULT, NONE }

    private class Candidate(val target: FillTarget, val field: StandardField, val score: Double, var who: Who, val section: Int, var index: Int = 0, val gendered: Boolean = false)

    fun match(targets: List<FillTarget>, headings: List<SectionHeading>, profile: Profile, choice: ProfileChoice): ProfileMatch {
        val ordered = headings.sortedWith(compareBy({ it.page }, { it.top }))
        val sections = ordered.map { classifyHeading(it.text) }
        fun sectionAt(t: FillTarget): Int {
            val top = (t.labelRect ?: t.rect)?.top ?: return -1
            return ordered.indexOfLast { it.page < t.page || (it.page == t.page && it.top <= top + 1f) }
        }

        val candidates = mutableListOf<Candidate>()
        val groups = mutableListOf<Triple<FillTarget, Int, Who>>()
        val unmatched = mutableListOf<FillTarget>()
        for (t in targets) {
            if (t.kind == TargetKind.TEXT && t.current.isNotBlank()) { unmatched += t; continue }
            val section = sectionAt(t)
            val sectionWho = sectionWho(sections, section)
            if (t.kind == TargetKind.CHECK_GROUP) {
                groups += Triple(t, section, sectionWho)
                continue
            }
            val parsed = parseLabel(t.label)
            val best = best(parsed.tokens)
            if (best == null) { unmatched += t; continue }
            val who = parsed.who.takeIf { it != Who.NONE } ?: sectionWho
            candidates += Candidate(t, best.first, best.second, who, section, gendered = parsed.gendered && who == Who.PARENT)
        }

        // Adults: the n-th time a field comes in the same block, in reading order, is the n-th adult.
        val parents = candidates.filter { it.who == Who.PARENT }
        parents.groupBy { it.section to it.field.key }.values.forEach { same ->
            same.sortedWith(compareBy({ it.target.page }, { rowOf(it.target) }, { (it.target.labelRect ?: it.target.rect)?.left ?: 0f })).forEachIndexed { i, c -> c.index = i }
        }
        // No title at all but the same field twice on one row: two columns, so two adults.
        candidates.filter { it.who == Who.NONE }.groupBy { it.target.page to it.field.key }.values.forEach { same ->
            val onRow = same.filter { a -> same.any { b -> b !== a && sameRow(a.target, b.target) } }
            onRow.sortedBy { (it.target.labelRect ?: it.target.rect)?.left ?: 0f }.forEachIndexed { i, c -> c.who = Who.PARENT; c.index = i }
        }

        val proposals = mutableListOf<ProfileProposal>()
        for (c in candidates) {
            val person = personFor(c.who, c.index, c.field, profile, choice)
            val proposal = person?.let { propose(c, it) }
            if (proposal == null) unmatched += c.target else proposals += proposal
        }
        for ((t, section, sectionWho) in groups) {
            val proposal = group(t, sectionWho, profile, choice)
            if (proposal == null) unmatched += t else proposals += proposal
        }
        val order = targets.withIndex().associate { it.value.id to it.index }
        return ProfileMatch(proposals.sortedBy { order[it.target.id] ?: 0 }, unmatched.sortedBy { order[it.id] ?: 0 })
    }

    // ---- text fields ----

    private fun propose(c: Candidate, person: Person): ProfileProposal? {
        val raw = person.fields[c.field.key]?.takeIf { it.isNotBlank() } ?: return null
        val formatted = format(c.field.kind, raw)
        // "Père" / "mère" are read by order of the adults, not by who is the father: always "À vérifier".
        val weak = c.score < STRONG || c.gendered
        val source = ProfileSource(nameOf(person), label(c.field))
        if (c.target.kind == TargetKind.CHOICE) {
            val index = c.target.options.indexOfFirst { normalize(it.label) == normalize(formatted) }
            if (index < 0) return null
            return ProfileProposal(c.target, person.id, c.field.key, c.target.options[index].label, index, weak, source)
        }
        return ProfileProposal(c.target, person.id, c.field.key, formatted, null, weak, source)
    }

    private fun format(kind: FieldKind, raw: String): String = when (kind) {
        FieldKind.DATE -> ProfileFormat.formatDate(raw)
        FieldKind.PHONE -> ProfileFormat.formatPhone(raw)
        FieldKind.SOCIAL_SECURITY -> ProfileFormat.formatSocialSecurity(raw)
        else -> raw.trim()
    }

    private fun personFor(who: Who, index: Int, field: StandardField, profile: Profile, choice: ProfileChoice): Person? {
        val parents = choice.parentIds
        val id = when (who) {
            Who.CHILD -> choice.childId
            Who.COVERING -> parents.firstOrNull()
            Who.PARENT -> parents.getOrNull(index)
            Who.PARENT_1 -> parents.getOrNull(0)
            Who.PARENT_2 -> parents.getOrNull(1)
            Who.ADULT -> parents.firstOrNull() ?: choice.childId
            Who.NONE -> if (field.key in CHILD_FIELDS) choice.childId ?: parents.firstOrNull() else parents.firstOrNull() ?: choice.childId
        }
        return id?.let { profile.person(it) }
    }

    // ---- groups of boxes ----

    private fun group(t: FillTarget, sectionWho: Who, profile: Profile, choice: ProfileChoice): ProfileProposal? {
        val options = t.options.map { normalize(it.label) }
        val parsed = parseLabel(t.label)
        val explicit = parsed.who.takeIf { it != Who.NONE } ?: sectionWho

        fun person(who: Who, fallbackChild: Boolean): Person? = personFor(
            if (who == Who.NONE) (if (fallbackChild) Who.CHILD else Who.ADULT) else who,
            0, StandardField("", "", "", "", FieldKind.TEXT), profile, choice,
        )

        // Sex
        val male = options.indexOfFirst { it in MALE }
        val female = options.indexOfFirst { it in FEMALE }
        if (male >= 0 && female >= 0) {
            val childish = options.any { it in setOf("garcon", "fille", "boy", "girl") }
            val p = person(explicit, childish) ?: return null
            val field = catalogue["gender"] ?: return null
            val value = p.fields["gender"]?.takeIf { it.isNotBlank() } ?: return null
            val first = normalize(value).split(' ').firstOrNull().orEmpty()
            val index = when {
                first in MALE -> male
                first in FEMALE -> female
                else -> return null
            }
            return ProfileProposal(t, p.id, field.key, t.options[index].label, index, false, ProfileSource(nameOf(p), label(field)))
        }

        // Scheme of the social security
        val general = options.indexOfFirst { it == "general" || it == "regime general" }
        if (general >= 0 && options.any { it == "maritime" || it == "msa" }) {
            val field = catalogue["social_security_regime"] ?: return null
            var p = person(explicit, false) ?: return null
            var fromCover = false
            var value = p.fields[field.key]?.takeIf { it.isNotBlank() }
            // A child has no scheme of its own: the one of the first adult is proposed, "À vérifier".
            if (value == null && p.type == PersonType.CHILD) {
                val cover = choice.parentIds.firstOrNull()?.let { profile.person(it) }
                value = cover?.fields?.get(field.key)?.takeIf { it.isNotBlank() }
                if (value != null) { p = cover!!; fromCover = true }
            }
            if (value == null) return null
            val norm = normalize(value)
            val exact = options.indexOfFirst { o -> o.isNotBlank() && o != "autres" && o != "autre" && (norm == o || norm.split(' ').contains(o) || norm.contains(o)) }
            if (exact >= 0) return ProfileProposal(t, p.id, field.key, t.options[exact].label, exact, fromCover, ProfileSource(nameOf(p), label(field)))
            val other = options.indexOfFirst { it == "autres" || it == "autre" }
            if (other < 0) return null
            return ProfileProposal(t, p.id, field.key, t.options[other].label, other, true, ProfileSource(nameOf(p), label(field)))
        }

        // Yes / no
        val yes = options.indexOfFirst { it == "oui" || it == "yes" }
        val no = options.indexOfFirst { it == "non" || it == "no" }
        if (yes >= 0 && no >= 0) {
            val best = best(parsed.tokens) ?: return null
            val field = best.first
            val p = person(if (parsed.who != Who.NONE) parsed.who else sectionWho, field.key in CHILD_FIELDS) ?: return null
            val value = p.fields[field.key]?.trim().orEmpty()
            val source = ProfileSource(nameOf(p), label(field))
            val weak = best.second < STRONG
            return when {
                field.key in PRESENCE_FIELDS ->
                    if (value.isNotEmpty()) ProfileProposal(t, p.id, field.key, t.options[yes].label, yes, weak, source)
                    // An empty field is not proof of "no": it is proposed, but "À vérifier" and unticked.
                    else ProfileProposal(t, p.id, field.key, t.options[no].label, no, true, source)
                normalize(value) in YES -> ProfileProposal(t, p.id, field.key, t.options[yes].label, yes, weak, source)
                normalize(value) in NO -> ProfileProposal(t, p.id, field.key, t.options[no].label, no, weak, source)
                else -> null
            }
        }
        return null
    }

    // ---- the label ----

    private class Parsed(val tokens: Set<String>, val who: Who, val gendered: Boolean = false)

    private fun parseLabel(text: String): Parsed {
        var s = normalize(text)
        var who = Who.NONE
        for ((regex, w) in QUALIFIERS) {
            val m = regex.find(s) ?: continue
            if (who == Who.NONE) who = w
            s = s.removeRange(m.range).trim()
        }
        return Parsed(tokensOf(s), who, GENDERED.containsMatchIn(normalize(text)))
    }

    private fun best(tokens: Set<String>): Pair<StandardField, Double>? {
        if (tokens.isEmpty()) return null
        val scored = catalogue.fields.map { f -> f to phrases(f).maxOf { score(tokens, it) } }.filter { it.second >= WEAK }
        val top = scored.maxOfOrNull { it.second } ?: return null
        val atTop = scored.filter { it.second == top }
        // Two fields as likely as each other: leave it empty.
        return if (atTop.size == 1) atTop.first().first to top else null
    }

    private val phraseCache = HashMap<String, List<Set<String>>>()

    private fun phrases(f: StandardField): List<Set<String>> = phraseCache.getOrPut(f.key) {
        (f.synonyms + f.labelFr + f.labelEn).map { tokensOf(normalize(it)) }.filter { it.isNotEmpty() }.distinct()
    }

    private fun score(label: Set<String>, phrase: Set<String>): Double {
        val common = label.count { it in phrase }
        return if (common == 0) 0.0 else 2.0 * common / (label.size + phrase.size)
    }

    private fun classifyHeading(text: String): Who {
        val n = normalize(text)
        return when {
            Regex("""\b(responsable|parent|tuteur|tutrice|representant)s?( legal| legaux)?\s*(1|un)\b""").containsMatchIn(n) -> Who.PARENT_1
            Regex("""\b(responsable|parent|tuteur|tutrice|representant)s?( legal| legaux)?\s*(2|deux)\b""").containsMatchIn(n) -> Who.PARENT_2
            Regex("""\b(responsables?|parents?|tuteurs?|tutrices?|representants?|pere|mere|famille|parents|guardian|guardians)\b""").containsMatchIn(n) -> Who.PARENT
            Regex("""\b(enfant|enfants|eleve|child|student|pupil)\b""").containsMatchIn(n) -> Who.CHILD
            else -> Who.NONE
        }
    }

    /** The last title that says whose block it is, from the title [section] back (an unknown title keeps the one before). */
    private fun sectionWho(sections: List<Who>, section: Int): Who {
        if (section < 0) return Who.NONE
        for (i in section downTo 0) if (sections[i] != Who.NONE) return sections[i]
        return Who.NONE
    }

    private fun nameOf(p: Person) = p.displayName.ifBlank { p.type.name.lowercase().replaceFirstChar { it.uppercase() } }

    private fun label(f: StandardField) = if (english) f.labelEn else f.labelFr

    private fun rowOf(t: FillTarget): Int = (((t.labelRect ?: t.rect)?.top) ?: 0f).toInt() / ROW

    private fun sameRow(a: FillTarget, b: FillTarget): Boolean {
        val x = a.labelRect ?: a.rect ?: return false
        val y = b.labelRect ?: b.rect ?: return false
        return a.page == b.page && FillGeometry.sameRow(x, y)
    }

    companion object {
        /** Dice score from which a match is sure. */
        const val STRONG = 0.85

        /** Dice score from which a match is proposed, "À vérifier". Below it the label stays empty. */
        const val WEAK = 0.6

        private const val ROW = 6

        private val GENDERED = Regex("""\b(pere|mere|father|mother)\b""")

        /** Fields that are about the child when the form says nothing else and a child was chosen. */
        private val CHILD_FIELDS = setOf(
            "school", "class", "teacher", "school_year", "canteen", "after_school", "allergies", "treatments", "vaccinations", "blood_type",
        )

        /** Fields asked as yes/no whether something is written. */
        private val PRESENCE_FIELDS = setOf("allergies", "treatments")

        private val MALE = setOf("garcon", "homme", "masculin", "m", "monsieur", "mr", "boy", "male")
        private val FEMALE = setOf("fille", "femme", "feminin", "f", "madame", "mme", "girl", "female")
        private val YES = setOf("oui", "yes", "o")
        private val NO = setOf("non", "no", "n")

        private val STOP = setOf(
            "de", "du", "des", "la", "les", "l", "d", "un", "une", "et", "au", "aux", "en", "the", "of", "your", "vos", "votre",
            "son", "sa", "ses", "mon", "ma", "mes", "ou", "or", "and", "s", "e", "es",
        )

        private val QUALIFIERS: List<Pair<Regex, Who>> = listOf(
            Regex("""\b(de la |de l |du )?(personne|assure|assuree|parent|responsable)s? qui couvre( l enfant| ses enfants)?\b""") to Who.COVERING,
            Regex("""\b(de |du |des |d )?(responsable|parent|tuteur|tutrice|representant)s?( legal| legaux)? (1|un)\b""") to Who.PARENT_1,
            Regex("""\b(de |du |des |d )?(responsable|parent|tuteur|tutrice|representant)s?( legal| legaux)? (2|deux)\b""") to Who.PARENT_2,
            Regex("""\b(de la |de l |du |des |d )?(responsable|parent|pere|mere|tuteur|tutrice|representant)s?( legal| legaux)?\b""") to Who.PARENT,
            Regex("""\b(de la |de l |du |de |d )?(enfant|eleve|child|student|pupil)s?\b""") to Who.CHILD,
            Regex("""\b(du |de la |de l )?(demandeur|demandeuse|declarant|declarante|applicant)\b""") to Who.ADULT,
        )

        /** Lower case, accents folded, `N°` as "numero", `né(e)` as "nee", every other mark a space. */
        fun normalize(text: String): String {
            var s = text.lowercase()
            s = Regex("""\bn\s*[°º˚]""").replace(s, "numero ")
            s = Regex("""\(\s*(e|s|es)\s*\)""").replace(s) { it.groupValues[1] }
            s = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            s = s.replace(Regex("""[^a-z0-9]+"""), " ")
            return s.trim()
        }

        /** The words that count: small words are dropped. */
        fun tokensOf(normalized: String): Set<String> = normalized.split(' ').filter { it.isNotEmpty() && it !in STOP }.toSet()
    }
}
