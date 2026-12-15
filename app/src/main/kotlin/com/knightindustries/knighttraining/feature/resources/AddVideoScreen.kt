package com.knightindustries.knighttraining.feature.resources

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.SubcomposeAsyncImage
import com.knightindustries.knighttraining.AppContainer
import com.knightindustries.knighttraining.R
import com.knightindustries.knighttraining.core.importing.VideoImportModel
import com.knightindustries.knighttraining.core.importing.VideoImportModel.Failure
import com.knightindustries.knighttraining.core.importing.VideoImportModel.Phase
import com.knightindustries.knighttraining.core.importing.VideoImportModel.PrimaryAction
import com.knightindustries.knighttraining.core.model.Resource
import com.knightindustries.knighttraining.core.net.PlaylistDetection
import com.knightindustries.knighttraining.core.net.YouTubePlaylistItem
import com.knightindustries.knighttraining.ui.clockText
import com.knightindustries.knighttraining.ui.currentLocale
import kotlinx.coroutines.launch

/** Add Video's ViewModel: [VideoImportModel] in the ViewModel's scope, the field's text as Compose state. */
class AddVideoViewModel(container: AppContainer) : ViewModel() {
    val model = VideoImportModel(container.store, container.youTube, container.linkMetadata, viewModelScope, container::track)

    var linkText by mutableStateOf("")
        private set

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
 * Add Video (iOS `AddVideoScreen`): paste a link, review what it points at, add it. A video shows
 * a read-only preview; a playlist its videos to pick from, all new ones selected; a link naming
 * both asks which. What can't be read gets an explanation and Retry, never empty fields.
 */
@Composable
fun AddVideoScreen(viewModel: AddVideoViewModel, onClose: () -> Unit, onOpenExisting: (Resource) -> Unit) {
    val model = viewModel.model
    val phase by model.phase.collectAsStateWithLifecycle()
    val selected by model.selectedVideoIds.collectAsStateWithLifecycle()
    val saving by model.isSaving.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    // The model's getters read its flows' current values; keyed here so they follow them.
    val action = remember(phase, selected, saving) { model.primaryAction }
    val canSave = remember(phase, selected, saving) { model.canSave }

    AddResourceScaffold(
        title = stringResource(if (phase is Phase.Playlist) R.string.import_playlist else R.string.add_video),
        onClose = onClose,
        bottomButton = {
            when (action) {
                PrimaryAction.Add -> PinnedPrimaryButton(stringResource(R.string.add_to_library), enabled = canSave, busy = saving) { viewModel.save(onClose) }
                is PrimaryAction.ViewInLibrary -> PinnedPrimaryButton(stringResource(R.string.view_in_library)) { onOpenExisting(action.resource) }
                is PrimaryAction.ImportSelected -> PinnedPrimaryButton(
                    pluralStringResource(R.plurals.import_n_videos, action.count, action.count),
                    enabled = canSave,
                    busy = saving,
                ) { viewModel.save(onClose) }
                PrimaryAction.Done -> PinnedPrimaryButton(stringResource(R.string.done), onClick = onClose)
            }
        },
    ) {
        if (phase == Phase.Empty) {
            AddHero(Icons.AutoMirrored.Rounded.PlaylistPlay, stringResource(R.string.import_videos), stringResource(R.string.import_videos_body))
        }
        LinkField(
            value = viewModel.linkText,
            onValueChange = viewModel::updateLink,
            label = stringResource(R.string.video_link),
            showsIcon = true,
            onPaste = viewModel::paste,
            onCommit = { if (viewModel.linkText.isNotBlank()) model.retry() },
            onClear = viewModel::clear,
            focusRequester = focus,
        )
        when (val current = phase) {
            Phase.Empty -> SupportedImports(model.supportsPlaylists)
            Phase.Loading -> LoadingDetails()
            is Phase.Video -> VideoPreview(current.preview)
            is Phase.Choosing -> Choice(onVideo = model::chooseVideo, onPlaylist = model::choosePlaylist)
            is Phase.Playlist -> Playlist(current.preview, selected, saving, onToggle = model::toggle, onToggleAll = model::toggleAll)
            is Phase.UnreadablePlaylist -> if (current.detection == PlaylistDetection.WatchLater) {
                MessageCard(stringResource(R.string.watch_later_unreadable), stringResource(R.string.watch_later_unreadable_detail))
            } else {
                MessageCard(stringResource(R.string.liked_unreadable), stringResource(R.string.liked_unreadable_detail))
            }
            is Phase.Failed -> when (current.failure) {
                Failure.INVALID_LINK -> MessageCard(stringResource(R.string.not_a_link), stringResource(R.string.not_a_link_detail))
                Failure.VIDEO_UNAVAILABLE -> MessageCard(stringResource(R.string.video_unavailable), stringResource(R.string.video_unavailable_detail), model::retry)
                Failure.PLAYLIST_NOT_FOUND_OR_PRIVATE -> MessageCard(stringResource(R.string.playlist_not_found), stringResource(R.string.playlist_not_found_detail), model::retry)
                Failure.PLAYLIST_LOAD_FAILED -> MessageCard(stringResource(R.string.playlist_load_failed), stringResource(R.string.playlist_load_failed_detail), model::retry)
            }
        }
    }
}

/** What the field accepts, as plain reference text: nothing here is tappable. Playlists only with an API key. */
@Composable
private fun SupportedImports(supportsPlaylists: Boolean) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.supported_imports), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SupportedImport(Icons.Rounded.PlayCircleOutline, stringResource(R.string.individual_video_links))
        if (supportsPlaylists) {
            SupportedImport(Icons.AutoMirrored.Rounded.PlaylistPlay, stringResource(R.string.entire_playlists))
            Text(stringResource(R.string.playlist_choose_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SupportedImport(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun VideoPreview(preview: VideoImportModel.VideoPreview) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).semantics(mergeDescendants = true) {}) {
            VideoThumbnail(preview.thumbnailUrl, Modifier.fillMaxWidth())
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(preview.title, style = MaterialTheme.typography.titleMedium)
                preview.creator?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (preview.durationSeconds != null || preview.isYouTube) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                        val meta = MaterialTheme.colorScheme.onSurfaceVariant
                        preview.durationSeconds?.let {
                            Icon(Icons.Rounded.Schedule, contentDescription = null, tint = meta, modifier = Modifier.size(16.dp))
                            Text(shortDuration(it), style = MaterialTheme.typography.bodySmall, color = meta)
                        }
                        if (preview.durationSeconds != null && preview.isYouTube) Text("·", style = MaterialTheme.typography.bodySmall, color = meta)
                        if (preview.isYouTube) {
                            Icon(Icons.Rounded.SmartDisplay, contentDescription = null, tint = meta, modifier = Modifier.size(16.dp))
                            Text("YouTube", style = MaterialTheme.typography.bodySmall, color = meta)
                        }
                    }
                }
            }
        }
        if (preview.isAlreadyInLibrary) {
            ExistingNotice(stringResource(R.string.already_in_library), stringResource(R.string.video_already_in_library))
        } else {
            StatusLine(stringResource(R.string.ready_to_import))
        }
    }
}

@Composable
private fun Choice(onVideo: () -> Unit, onPlaylist: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.link_has_video_and_playlist), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.which_to_add), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ChoiceRow(Icons.Rounded.PlayCircleOutline, stringResource(R.string.just_this_video), stringResource(R.string.just_this_video_detail), onVideo)
        ChoiceRow(Icons.AutoMirrored.Rounded.PlaylistPlay, stringResource(R.string.whole_playlist), stringResource(R.string.whole_playlist_detail), onPlaylist)
    }
}

@Composable
private fun ChoiceRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(role = Role.Button, onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Playlist(
    preview: VideoImportModel.PlaylistPreview,
    selected: Set<String>,
    saving: Boolean,
    onToggle: (String) -> Unit,
    onToggleAll: () -> Unit,
) {
    val importable = preview.importableItems
    val allSelected = importable.isNotEmpty() && selected.size == importable.size
    Column {
        StatusLine(stringResource(R.string.playlist_detected))
        Row(
            Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(12.dp).semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VideoThumbnail(preview.info?.thumbnailUrl, Modifier.width(96.dp).clip(RoundedCornerShape(8.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(preview.info?.title ?: stringResource(R.string.youtube_playlist), style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                preview.info?.channelTitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                val count = pluralStringResource(R.plurals.video_count, preview.items.size, preview.items.size)
                Text(
                    preview.totalDurationSeconds?.let { "$count · ${shortDuration(it)}" } ?: count,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (preview.isEntirelyInLibrary) {
            Gap(16)
            ExistingNotice(stringResource(R.string.all_videos_in_library), stringResource(R.string.nothing_new_to_import))
        } else if (preview.alreadyInLibrary.isNotEmpty()) {
            Gap(16)
            val count = preview.alreadyInLibrary.size
            ExistingNotice(pluralStringResource(R.plurals.videos_already_in_library, count, count), stringResource(R.string.only_new_videos))
        }
        Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.kinds_video), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (importable.isNotEmpty()) {
                TextButton(onClick = onToggleAll, enabled = !saving) {
                    Text(
                        stringResource(
                            when {
                                allSelected -> R.string.deselect_all
                                preview.alreadyInLibrary.isEmpty() -> R.string.select_all
                                else -> R.string.select_all_new
                            },
                        ),
                    )
                }
            }
        }
        preview.items.forEach { item ->
            PlaylistRow(item, preview.durations[item.videoId], inLibrary = item.videoId in preview.alreadyInLibrary, selected = item.videoId in selected, enabled = !saving) { onToggle(item.videoId) }
        }
        val footnote: @Composable (String) -> Unit = { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp)) }
        if (preview.isTruncated) footnote(stringResource(R.string.showing_first_videos, preview.items.size))
        if (preview.unavailableCount > 0) footnote(pluralStringResource(R.plurals.private_videos_left_out, preview.unavailableCount, preview.unavailableCount))
        if (preview.repeatedCount > 0) footnote(pluralStringResource(R.plurals.repeated_videos_shown_once, preview.repeatedCount, preview.repeatedCount))
    }
}

/** A row in the playlist: a checkbox, or, for a video already in the library, a plain check that can't be selected. */
@Composable
private fun PlaylistRow(item: YouTubePlaylistItem, durationSeconds: Long?, inLibrary: Boolean, selected: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val rowModifier = if (inLibrary) {
        Modifier.semantics(mergeDescendants = true) {}
    } else {
        Modifier.toggleable(value = selected, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
    }
    Column(rowModifier) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) {
                if (inLibrary) {
                    Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Checkbox(checked = selected, onCheckedChange = null, enabled = enabled)
                }
            }
            VideoThumbnail(item.thumbnailUrl, Modifier.width(64.dp).clip(RoundedCornerShape(6.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (inLibrary) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val parts = listOfNotNull(
                    if (inLibrary) stringResource(R.string.in_your_library) else null,
                    durationSeconds?.let { clockText(it.toInt()) },
                )
                if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider()
    }
}

/** A 16:9 thumbnail, with a placeholder while loading or without one. */
@Composable
private fun VideoThumbnail(url: String?, modifier: Modifier = Modifier) {
    Box(modifier.aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        val placeholder: @Composable () -> Unit = {
            Icon(Icons.Rounded.SmartDisplay, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (url == null) {
            placeholder()
        } else {
            SubcomposeAsyncImage(
                model = url, contentDescription = null, contentScale = ContentScale.Crop,
                loading = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { placeholder() } },
                error = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { placeholder() } },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** "24 min", "8 hr, 35 min", or seconds under a minute: ICU's localized short units, never hand-built. */
@Composable
private fun shortDuration(seconds: Long): String {
    val locale = currentLocale()
    return remember(seconds, locale) {
        val format = MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT)
        if (seconds < 60) {
            format.format(Measure(seconds, MeasureUnit.SECOND))
        } else {
            val hours = seconds / 3600
            val minutes = (seconds % 3600) / 60
            val measures = listOfNotNull(
                Measure(hours, MeasureUnit.HOUR).takeIf { hours > 0 },
                Measure(minutes, MeasureUnit.MINUTE).takeIf { minutes > 0 || hours == 0L },
            )
            format.formatMeasures(*measures.toTypedArray())
        }
    }
}
