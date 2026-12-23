package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.pdf.FieldKind
import dev.pfongkye.ideas.pdf.FormField
import dev.pfongkye.ideas.pdf.PageRect
import dev.pfongkye.ideas.pdf.PageSize
import dev.pfongkye.ideas.pdf.PdfEngine
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds what the user can fill by voice. Pure apart from [extract], which only reads from a [PdfEngine].
 *
 * - AcroForm fields become targets as they are. A field with no accessibility label takes the nearest label of the text layer.
 * - On a flat page, labels are found in the text layer: a text ending with a colon or followed by dotted leaders
 *   (`NOM :`, `Adresse ........`), and groups of boxes (`GARÇON □ FILLE □`, `RÉGIME : GÉNÉRAL □ MARITIME □ MSA □`).
 * - A page with neither fields nor text is a scan: [ExtractionResult.NoTextLayer].
 *
 * Not verified on a device: the granularity and coordinate space of the platform's text layer. Positions are dropped when
 * they fall outside the page and approximated when the platform reports only one box for a run.
 */
object TargetExtractor {
    /** Characters printed for an empty tick box. */
    private const val BOXES = "□☐▢❏❑◻⬜"
    private val BOX = Regex("[$BOXES]")
    private val SEPARATOR = Regex(""":(?=\s|$)|[.…]{3,}|_{3,}|-{4,}""")
    private const val MARGIN = 24f
    private const val MIN_VALUE_WIDTH = 24f
    private const val MAX_LABEL_CHARS = 60
    private const val MAX_LABEL_WORDS = 10
    private const val MAX_HEADING_CHARS = 50
    private val NUMBERED_TITLE = Regex("""^\d+\s*[-–.)]\s*\p{L}""")

    /** Labels searched for when the text layer gave nothing, which is a last resort. Capital letters and accents are ignored. */
    val COMMON_LABELS = listOf(
        "NOM", "PRÉNOM", "DATE DE NAISSANCE", "LIEU DE NAISSANCE", "ADRESSE", "CODE POSTAL", "VILLE",
        "TÉLÉPHONE", "TÉL", "COURRIEL", "EMAIL", "PROFESSION", "NATIONALITÉ",
    )

    /** Reads every page of [engine]. */
    suspend fun extract(engine: PdfEngine): ExtractionResult {
        val pages = List(engine.pageCount) { page ->
            PageInput(page, engine.pageSize(page), engine.fields(page), engine.runs(page))
        }
        // The last resort needs the engine, so it is applied here, only for pages with nothing at all.
        val searched = pages.map { p ->
            if (p.fields.isEmpty() && p.runs.none { it.text.isNotBlank() }) {
                p.copy(found = COMMON_LABELS.mapNotNull { label -> engine.search(p.page, label).firstOrNull()?.let { label to it } })
            } else {
                p
            }
        }
        return extract(searched)
    }

    class PageInput(
        val page: Int,
        val size: PageSize,
        val fields: List<FormField>,
        val runs: List<TextRun>,
        /** Results of a search for [COMMON_LABELS]: the label and where it is. */
        val found: List<Pair<String, PageRect>> = emptyList(),
    ) {
        fun copy(found: List<Pair<String, PageRect>>) = PageInput(page, size, fields, runs, found)
    }

    fun extract(pages: List<PageInput>): ExtractionResult {
        val targets = pages.flatMap { forPage(it) }
        if (targets.isNotEmpty()) {
            val headings = pages.flatMap { headingsOf(it.page, LineBuilder.build(it.runs, it.size)) }
            return ExtractionResult.Found(targets, positioned = targets.any { it.rect != null }, headings = headings)
        }
        val anyText = pages.any { p -> p.runs.any { it.text.isNotBlank() } }
        return if (anyText) ExtractionResult.NoTargets else ExtractionResult.NoTextLayer
    }

    /** The targets of one page, with ids `p<page+1>t<n>` in reading order. */
    fun forPage(input: PageInput): List<FillTarget> {
        val lines = LineBuilder.build(input.runs, input.size)
        val fromText = fromLines(input.page, lines, input.size)
        val fromFields = fromFields(input.page, input.fields, fromText, lines)
        val found = input.found.map { (label, rect) -> searched(input, label, rect) }
        // Fields win. Text-layer targets that sit on a field are not offered twice.
        val textOnly = if (fromFields.isEmpty()) fromText else fromText.filter { t -> fromFields.none { f -> sameSpot(f, t) } }
        val all = (fromFields + textOnly + found).let { list ->
            if (list.all { it.rect != null }) list.sortedWith(compareBy({ (it.labelRect ?: it.rect)!!.top.toInt() / 6 }, { (it.labelRect ?: it.rect)!!.left })) else list
        }
        return all.mapIndexed { i, t -> t.copy(id = "p${input.page + 1}t${i + 1}") }
    }

    /** Short lines of capitals, or numbered (`1 - ENFANT`), with no separator and no box: section titles. */
    internal fun headingsOf(page: Int, lines: List<TextLine>): List<SectionHeading> = lines.mapNotNull { line ->
        val text = line.text.trim()
        val letters = text.filter { it.isLetter() }
        val shouted = letters.length >= 3 && letters.all { it.isUpperCase() }
        val numbered = NUMBERED_TITLE.containsMatchIn(text)
        if (text.length > MAX_HEADING_CHARS || letters.length < 3 || !(shouted || numbered)) return@mapNotNull null
        if (SEPARATOR.containsMatchIn(text) || BOX.containsMatchIn(text)) return@mapNotNull null
        line.rect(0, line.text.length)?.let { SectionHeading(page, it.top, text) }
    }

    private fun sameSpot(field: FillTarget, text: FillTarget): Boolean {
        val a = field.rect ?: return false
        val b = text.rect ?: text.labelRect ?: return false
        val v = min(a.bottom, b.bottom) - max(a.top, b.top)
        val h = min(a.right, b.right) - max(a.left, b.left)
        return v > 0 && h > 0 && field.kind == text.kind
    }

    private fun searched(input: PageInput, label: String, rect: PageRect): FillTarget {
        val right = input.size.width - MARGIN
        val value = PageRect(min(rect.right + 4f, right - MIN_VALUE_WIDTH), rect.top, max(rect.right + 4f + MIN_VALUE_WIDTH, right), rect.bottom)
        return FillTarget("", input.page, TargetKind.TEXT, label.lowercase().replaceFirstChar { it.uppercase() }, rect = value, labelRect = rect, source = TargetSource.APPROXIMATE)
    }

    // ---- text layer ----

    internal fun fromLines(page: Int, lines: List<TextLine>, size: PageSize): List<FillTarget> {
        val out = mutableListOf<FillTarget>()
        for (line in lines) {
            if (BOX.containsMatchIn(line.text)) {
                optionGroup(page, line)?.let { out += it }
            } else {
                out += textLabels(page, line, size)
            }
        }
        return avoidNeighbours(out)
    }

    /** A writing area stops before the next item on its row, even when that item is a separate piece of text. */
    private fun avoidNeighbours(targets: List<FillTarget>): List<FillTarget> = targets.map { t ->
        val rect = t.rect
        val label = t.labelRect
        if (t.kind != TargetKind.TEXT || rect == null || label == null) return@map t
        val nextLeft = targets.filter { n ->
            n !== t && n.labelRect != null && n.labelRect.left >= rect.left && sameRow(n.labelRect, rect)
        }.minOfOrNull { it.labelRect!!.left }
        if (nextLeft == null || nextLeft - 2f >= rect.right) t else t.copy(rect = rect.copy(right = max(nextLeft - 2f, rect.left + 1f)))
    }

    private class Label(val text: String, val start: Int, val end: Int, val separator: IntRange)

    private fun textLabels(page: Int, line: TextLine, size: PageSize): List<FillTarget> {
        val labels = mutableListOf<Label>()
        var from = 0
        for (m in SEPARATOR.findAll(line.text)) {
            val raw = line.text.substring(from, m.range.first)
            val lead = raw.length - raw.trimStart(' ', '\t', '-', '•', '*', '.', '…', '_').length
            val clean = raw.trim(' ', '\t', '-', '•', '*', '.', '…', '_')
            if (isLabel(clean)) labels += Label(clean, from + lead, from + lead + clean.length, m.range)
            from = m.range.last + 1
        }
        return labels.mapIndexed { i, label ->
            val labelRect = line.rect(label.start, label.end)
            val sepRect = line.rect(label.separator.first, label.separator.last + 1)
            val nextLeft = labels.getOrNull(i + 1)?.let { line.rect(it.start, it.end)?.left }
            val colon = line.text[label.separator.first] == ':'
            val rect = (sepRect ?: labelRect)?.let { anchor ->
                // After a colon the writing area starts behind it. Dotted leaders are the writing area.
                val l = if (colon) anchor.right + 2f else anchor.left
                val r = if (nextLeft != null) max(nextLeft - 2f, l + 1f) else max(size.width - MARGIN, l + MIN_VALUE_WIDTH)
                val top = min(anchor.top, labelRect?.top ?: anchor.top)
                val bottom = max(anchor.bottom, labelRect?.bottom ?: anchor.bottom)
                PageRect(l, top, r, bottom)
            }
            FillTarget(
                id = "",
                page = page,
                kind = TargetKind.TEXT,
                label = label.text,
                rect = rect,
                labelRect = labelRect,
                source = if (line.approximate) TargetSource.APPROXIMATE else TargetSource.TEXT_LAYER,
            )
        }
    }

    private fun isLabel(text: String): Boolean {
        if (text.length !in 2..MAX_LABEL_CHARS) return false
        if (text.count { it.isLetter() } < 2) return false
        return text.split(Regex("\\s+")).size <= MAX_LABEL_WORDS
    }

    /** `RÉGIME : GÉNÉRAL □ MARITIME □`, `GARÇON □ FILLE □` (label before its box) or `□ OUI □ NON` (label after). */
    private fun optionGroup(page: Int, line: TextLine): FillTarget? {
        val text = line.text
        val glyphs = BOX.findAll(text).map { it.range.first }.toList()
        if (glyphs.isEmpty()) return null
        val before = text.substring(0, glyphs.first()).isNotBlank()
        var groupLabel: String? = null
        val options = mutableListOf<TargetOption>()
        if (before) {
            var start = 0
            glyphs.forEachIndexed { i, g ->
                var chunk = text.substring(start, g)
                if (i == 0) {
                    val colon = chunk.lastIndexOf(':')
                    if (colon >= 0) {
                        groupLabel = chunk.substring(0, colon).trim().takeIf { isLabel(it) }
                        chunk = chunk.substring(colon + 1)
                    }
                }
                val label = chunk.trim()
                if (label.any { it.isLetter() }) options += TargetOption(label, line.rect(g, g + 1))
                start = g + 1
            }
        } else {
            glyphs.forEachIndexed { i, g ->
                val end = glyphs.getOrNull(i + 1) ?: text.length
                val label = text.substring(g + 1, end).trim()
                if (label.any { it.isLetter() }) options += TargetOption(label, line.rect(g, g + 1))
            }
        }
        if (options.isEmpty()) return null
        val label = groupLabel ?: options.joinToString(" / ") { it.label }
        val boxes = options.mapNotNull { it.box }
        val rect = if (boxes.size == options.size) PageRect(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom }) else null
        val first = line.rect(0, text.length)
        return FillTarget(
            id = "",
            page = page,
            kind = TargetKind.CHECK_GROUP,
            label = label,
            options = options,
            rect = rect,
            labelRect = first,
            source = if (line.approximate) TargetSource.APPROXIMATE else TargetSource.TEXT_LAYER,
        )
    }

    // ---- AcroForm ----

    internal fun fromFields(page: Int, fields: List<FormField>, labelsOnPage: List<FillTarget>, lines: List<TextLine>): List<FillTarget> {
        val usable = fields.filter { it.editable }
        val out = mutableListOf<FillTarget>()
        // Ticks that sit on one row make one group, as GARÇON / FILLE do.
        val ticks = usable.filter { it.kind == FieldKind.CHECKBOX || it.kind == FieldKind.RADIO }
        val rows = mutableListOf<MutableList<FormField>>()
        for (f in ticks.sortedWith(compareBy({ it.rect.top }, { it.rect.left }))) {
            val row = rows.lastOrNull()
            if (row != null && sameRow(row.first().rect, f.rect)) row += f else rows += mutableListOf(f)
        }
        for (row in rows) {
            val options = row.map { f ->
                val label = f.label.ifBlank { wordsNextTo(lines, f.rect) }
                TargetOption(label, f.rect, f.index)
            }.filter { it.label.isNotBlank() }
            if (options.isEmpty()) continue
            val union = PageRect(row.minOf { it.rect.left }, row.minOf { it.rect.top }, row.maxOf { it.rect.right }, row.maxOf { it.rect.bottom })
            val group = nearestLabel(union, labelsOnPage)
            out += FillTarget(
                id = "", page = page, kind = TargetKind.CHECK_GROUP,
                label = group?.label?.takeIf { options.size > 1 || it != options.first().label } ?: options.joinToString(" / ") { it.label },
                options = options,
                current = row.firstOrNull { it.checked }?.let { f -> options.firstOrNull { it.fieldIndex == f.index }?.label }.orEmpty(),
                rect = union, labelRect = group?.labelRect, source = TargetSource.ACROFORM,
            )
        }
        for (f in usable) {
            if (f.kind != FieldKind.TEXT && f.kind != FieldKind.CHOICE) continue
            val near = nearestLabel(f.rect, labelsOnPage)
            val label = f.label.ifBlank { near?.label.orEmpty() }
            if (label.isBlank()) continue
            out += FillTarget(
                id = "", page = page,
                kind = if (f.kind == FieldKind.CHOICE) TargetKind.CHOICE else TargetKind.TEXT,
                label = label,
                options = f.options.map { TargetOption(it.label) },
                current = f.text,
                rect = f.rect, labelRect = near?.labelRect, source = TargetSource.ACROFORM, fieldIndex = f.index,
            )
        }
        return out
    }

    private fun sameRow(a: PageRect, b: PageRect): Boolean {
        val overlap = min(a.bottom, b.bottom) - max(a.top, b.top)
        return overlap >= 0.5f * min(a.height, b.height)
    }

    /** The label on the same row to the left of [rect], else the nearest above it. */
    private fun nearestLabel(rect: PageRect, candidates: List<FillTarget>): FillTarget? {
        var best: FillTarget? = null
        var bestScore = Float.MAX_VALUE
        for (c in candidates) {
            if (c.kind != TargetKind.TEXT && c.kind != TargetKind.CHECK_GROUP) continue
            val l = c.labelRect ?: continue
            val score = when {
                sameRow(l, rect) && l.right <= rect.left + 2f -> rect.left - l.right
                l.bottom <= rect.top + 2f -> 400f + (rect.top - l.bottom) * 3f + abs(l.left - rect.left)
                else -> continue
            }
            if (score < bestScore && score < 700f) {
                best = c
                bestScore = score
            }
        }
        return best
    }

    /** The words of the text layer just left, else just right, of [box] on its row, for a tick box with no label of its own. */
    private fun wordsNextTo(lines: List<TextLine>, box: PageRect): String {
        for (line in lines) {
            val idx = line.boxes.indices.filter { i -> line.boxes[i]?.let { sameRow(it, box) } == true }
            if (idx.isEmpty()) continue
            val left = idx.filter { line.boxes[it]!!.right <= box.left + 1f && box.left - line.boxes[it]!!.right < 90f }
            val right = idx.filter { line.boxes[it]!!.left >= box.right - 1f && line.boxes[it]!!.left - box.right < 90f }
            for (side in listOf(left, right)) {
                if (side.isEmpty()) continue
                val s = String(side.map { line.text[it] }.toCharArray()).trim().trim(':')
                val words = s.split(Regex("\\s+")).filter { it.isNotBlank() }
                val picked = if (side === left) words.takeLast(2) else words.take(2)
                if (picked.isNotEmpty() && picked.joinToString("").any { it.isLetter() }) return picked.joinToString(" ")
            }
        }
        return ""
    }
}
