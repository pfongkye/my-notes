package dev.pfongkye.ideas.learn.curriculum.ui

import dev.pfongkye.ideas.learn.curriculum.CurriculumEditor
import dev.pfongkye.ideas.learn.curriculum.Difficulty
import dev.pfongkye.ideas.learn.curriculum.DocumentSource
import dev.pfongkye.ideas.learn.curriculum.EditError
import dev.pfongkye.ideas.learn.settings.LearnBlock

/** One pack of the list. [indicative] shows the "Indicative example" label. */
data class CurriculumPackRow(val id: String, val name: String, val skillCount: Int, val indicative: Boolean, val user: Boolean)

enum class CurriculumStage { HOME, PROPOSE, REVIEW }

/** What the last action wants the user to know. The screen maps each to a string. */
sealed interface CurriculumMessage {
    data class Imported(val name: String) : CurriculumMessage
    data object ParentOnly : CurriculumMessage
    data class Approved(val count: Int) : CurriculumMessage
    data object EmptyDocument : CurriculumMessage
    data object InvalidTwice : CurriculumMessage
    data class ModelFailed(val detail: String) : CurriculumMessage
    data class FirstUse(val provider: String) : CurriculumMessage
    data class Blocked(val reason: LearnBlock) : CurriculumMessage
    data object Truncated : CurriculumMessage
    data class Refused(val error: EditError) : CurriculumMessage
}

/** A row of the tree outline. [accepted] is the node itself, [visible] is false under a rejected parent. */
data class ReviewNode(
    val id: String,
    val title: String,
    val depth: Int,
    val accepted: Boolean,
    val visible: Boolean,
    val levelLabel: String,
    val prerequisiteCount: Int,
)

/** The skill opened for editing. */
data class SelectedNode(
    val id: String,
    val title: String,
    val parentTitle: String?,
    val prerequisites: List<Pair<String, String>>,
    val prerequisiteChoices: List<Pair<String, String>>,
    val parentChoices: List<Pair<String, String>>,
    val levelFromId: String,
    val levelToId: String,
    val levels: List<Pair<String, String>>,
    val difficulties: Set<Difficulty>,
    val accepted: Boolean,
)

data class ReviewUi(
    val title: String,
    val nodes: List<ReviewNode>,
    val problems: List<String>,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val selected: SelectedNode? = null,
    val hasSubjects: Boolean = true,
)

data class CurriculumUiState(
    val profileName: String = "",
    val isChild: Boolean = false,
    val stage: CurriculumStage = CurriculumStage.HOME,
    val packs: List<CurriculumPackRow> = emptyList(),
    val importErrors: List<String> = emptyList(),
    val message: CurriculumMessage? = null,
    val busy: Boolean = false,
    val sources: List<DocumentSource> = emptyList(),
    val review: ReviewUi? = null,
    val approvedCount: Int? = null,
    val proposalText: String = "",
    val defaultLevel: String = "",
    val defaultLanguage: String = "en",
    val exportNonce: Int = 0,
)

/** Everything the curriculum screens can do. */
class CurriculumActions(
    val onBack: () -> Unit = {},
    val onImport: () -> Unit = {},
    val onDeletePack: (String) -> Unit = {},
    val onOpenPropose: () -> Unit = {},
    val onPropose: (subject: String, level: String, language: String, text: String, strict: Boolean) -> Unit = { _, _, _, _, _ -> },
    val onProposalText: (String) -> Unit = {},
    val onUseSource: (String) -> Unit = {},
    val onStartEmpty: () -> Unit = {},
    val onCopyExample: (String) -> Unit = {},
    val onCloseProposal: () -> Unit = {},
    val review: CurriculumReviewActions = CurriculumReviewActions(),
)

class CurriculumReviewActions(
    val onSelect: (String?) -> Unit = {},
    val onRename: (String, String) -> Unit = { _, _ -> },
    val onAddChild: (String?, String) -> Unit = { _, _ -> },
    val onAddSubject: (String) -> Unit = {},
    val onDelete: (String) -> Unit = {},
    val onMove: (String, String?) -> Unit = { _, _ -> },
    val onAddPrerequisite: (String, String) -> Unit = { _, _ -> },
    val onRemovePrerequisite: (String, String) -> Unit = { _, _ -> },
    val onSetLevel: (String, String, String) -> Unit = { _, _, _ -> },
    val onToggleDifficulty: (String, Difficulty) -> Unit = { _, _ -> },
    val onSetAccepted: (String, Boolean) -> Unit = { _, _ -> },
    val onAcceptAll: () -> Unit = {},
    val onUndo: () -> Unit = {},
    val onRedo: () -> Unit = {},
    val onApprove: () -> Unit = {},
    val onExport: () -> Unit = {},
    val onClose: () -> Unit = {},
)

/** The review screen model of [e]. Pure, so screenshots and tests build it without a view model. */
fun buildReviewUi(e: CurriculumEditor, selectedId: String?): ReviewUi {
    val d = e.draft
    val titleOf = { id: String -> d.skill(id)?.let { s -> s.titles[d.language] ?: s.id } ?: id }
    val nodes = ArrayList<ReviewNode>()
    fun walk(parent: String?, depth: Int) {
        for (s in d.childrenOf(parent)) {
            nodes += ReviewNode(
                s.id, titleOf(s.id), depth, s.id !in d.rejected, d.isAccepted(s.id) || s.id in d.rejected,
                d.levels.firstOrNull { it.id == s.levelFrom }?.label.orEmpty(), s.prerequisites.size,
            )
            walk(s.id, depth + 1)
        }
    }
    // Roots: skills without a parent, in draft order.
    walk(null, 0)
    val sel = selectedId?.let { d.skill(it) }?.let { s ->
        val below = d.subtreeIds(s.id)
        SelectedNode(
            id = s.id, title = titleOf(s.id), parentTitle = s.parentId?.let(titleOf),
            prerequisites = s.prerequisites.map { it to titleOf(it) },
            prerequisiteChoices = d.skills.filter { it.id != s.id && it.id !in s.prerequisites }.map { it.id to titleOf(it.id) },
            parentChoices = d.skills.filter { it.subjectId == s.subjectId && it.id !in below }.map { it.id to titleOf(it.id) },
            levelFromId = s.levelFrom, levelToId = s.levelTo, levels = d.levels.sortedBy { it.order }.map { it.id to it.label },
            difficulties = s.difficulties.toSet(), accepted = s.id !in d.rejected,
        )
    }
    return ReviewUi(
        title = d.names[d.language] ?: d.id, nodes = nodes, problems = e.problems(), canUndo = e.canUndo, canRedo = e.canRedo,
        selected = sel, hasSubjects = d.subjects.isNotEmpty(),
    )
}
