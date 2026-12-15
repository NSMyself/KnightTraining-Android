package com.knightindustries.knighttraining.feature.resources

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.SubcomposeAsyncImage
import com.knightindustries.knighttraining.AppContainer
import com.knightindustries.knighttraining.R
import com.knightindustries.knighttraining.core.importing.StudyImportModel
import com.knightindustries.knighttraining.core.importing.StudyImportModel.Failure
import com.knightindustries.knighttraining.core.importing.StudyImportModel.Phase
import com.knightindustries.knighttraining.core.importing.StudyImportModel.PrimaryAction
import com.knightindustries.knighttraining.core.model.Resource
import kotlinx.coroutines.launch

class AddStudyViewModel(private val container: AppContainer) : ViewModel() {
    val model = StudyImportModel(container.store, container.linkMetadata, viewModelScope, container::track)

    var linkText by mutableStateOf("")
        private set

    /** A connected account's own studies arrive by themselves, which the empty screen says. */
    var isLichessConnected by mutableStateOf(false)
        private set

    init {
        viewModelScope.launch { isLichessConnected = container.lichessCredentials.token() != null }
    }

    fun updateLink(text: String) {
        linkText = text
        model.updateLink(text)
    }

    fun paste(text: String) {
        model.paste(text)
        linkText = model.linkText
    }

    fun clear() {
        model.clear()
        linkText = ""
    }

    fun save(onSaved: () -> Unit) {
        viewModelScope.launch { if (model.save()) onSaved() }
    }
}

/**
 * Add Study (iOS `AddStudyScreen`): a Lichess study link, a read-only preview (its first chapter's
 * board), one tap to add. Mostly for someone else's study: the user's own sync by themselves.
 */
@Composable
fun AddStudyScreen(viewModel: AddStudyViewModel, onClose: () -> Unit, onOpenExisting: (Resource) -> Unit) {
    val model = viewModel.model
    val phase by model.phase.collectAsStateWithLifecycle()
    val saving by model.isSaving.collectAsStateWithLifecycle()
    val action = remember(phase, saving) { model.primaryAction }
    val canSave = remember(phase, saving) { model.canSave }

    AddResourceScaffold(
        title = stringResource(R.string.add_study),
        onClose = onClose,
        bottomButton = {
            when (action) {
                PrimaryAction.Add -> PinnedPrimaryButton(stringResource(R.string.add_to_library), enabled = canSave, busy = saving) { viewModel.save(onClose) }
                is PrimaryAction.ViewInLibrary -> PinnedPrimaryButton(stringResource(R.string.view_in_library)) { onOpenExisting(action.resource) }
            }
        },
    ) {
        if (phase == Phase.Empty) {
            AddHero(Icons.Rounded.GridOn, stringResource(R.string.import_study), stringResource(R.string.import_study_body))
        }
        LinkField(
            value = viewModel.linkText,
            onValueChange = viewModel::updateLink,
            label = stringResource(R.string.study_link),
            placeholder = "lichess.org/study/...",
            showsIcon = true,
            supporting = if (phase == Phase.Empty) ({ Text(stringResource(R.string.study_link_hint)) }) else null,
            onPaste = viewModel::paste,
            onCommit = { if (viewModel.linkText.isNotBlank()) model.retry() },
            onClear = viewModel::clear,
        )
        when (val current = phase) {
            Phase.Empty -> if (viewModel.isLichessConnected) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Autorenew, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.studies_sync_automatically), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Phase.Loading -> LoadingDetails()
            is Phase.Preview -> StudyPreview(current.preview)
            is Phase.Failed -> when (current.failure) {
                Failure.INVALID_LINK -> MessageCard(stringResource(R.string.not_a_link), stringResource(R.string.not_a_link_detail))
                Failure.NOT_A_STUDY -> MessageCard(stringResource(R.string.not_a_study), stringResource(R.string.not_a_study_detail))
                Failure.UNAVAILABLE -> MessageCard(stringResource(R.string.study_unavailable), stringResource(R.string.study_unavailable_detail), model::retry)
            }
        }
    }
}

@Composable
private fun StudyPreview(preview: StudyImportModel.StudyPreview) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(14.dp).semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.size(88.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
                val placeholder: @Composable () -> Unit = { Icon(Icons.Rounded.GridOn, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (preview.imageUrl == null) {
                    placeholder()
                } else {
                    SubcomposeAsyncImage(
                        model = preview.imageUrl, contentDescription = null, contentScale = ContentScale.Crop,
                        loading = { placeholder() }, error = { placeholder() }, modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(preview.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Rounded.GridOn, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    Text("Lichess", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (preview.isAlreadyInLibrary) {
            ExistingNotice(stringResource(R.string.already_in_library), stringResource(R.string.study_already_in_library))
        } else {
            StatusLine(stringResource(R.string.ready_to_import))
        }
    }
}
