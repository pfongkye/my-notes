package dev.pfongkye.ideas.learn.curriculum.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pfongkye.ideas.R

/**
 * The Curriculum screens of one profile. Owns the file picker and the share sheet, and shows the stage the view model
 * is in. [onBack] leaves the Curriculum screen.
 */
@Composable
fun CurriculumRoute(profileId: String, onBack: () -> Unit, vm: CurriculumViewModel = viewModel()) {
    val context = LocalContext.current
    LaunchedEffect(profileId) { vm.bind(profileId) }
    val state by vm.state.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.importFrom(uri) }
    val emptyName = stringResource(R.string.learn_curr_empty_name)
    val copyTemplate = stringResource(R.string.learn_curr_copy_note, COPY_ID_TOKEN)
    val actions = remember(vm, emptyName, copyTemplate) {
        vm.actions(
            onBack = onBack,
            onImport = { picker.launch(arrayOf("*/*")) },
            emptyName = emptyName,
            copyNote = { id -> copyTemplate.replace(COPY_ID_TOKEN, id) },
        )
    }
    LaunchedEffect(state.exportNonce) {
        if (state.exportNonce > 0) {
            vm.exportJson()?.let { json ->
                val send = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_TEXT, json)
                context.startActivity(Intent.createChooser(send, null))
            }
        }
    }
    when (state.stage) {
        CurriculumStage.HOME -> {
            BackHandler(onBack = onBack)
            CurriculumHomeScreen(state, actions)
        }
        CurriculumStage.PROPOSE -> {
            BackHandler(onBack = actions.onCloseProposal)
            CurriculumProposeScreen(state, actions)
        }
        CurriculumStage.REVIEW -> {
            BackHandler(onBack = actions.review.onClose)
            CurriculumReviewScreen(state, actions)
        }
    }
}

private const val COPY_ID_TOKEN = "\u0001ID\u0001"
