package com.knightindustries.knighttraining.feature.resources

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.knightindustries.knighttraining.AppContainer
import com.knightindustries.knighttraining.R
import com.knightindustries.knighttraining.core.model.Resource
import com.knightindustries.knighttraining.core.store.allResources
import com.knightindustries.knighttraining.ui.kindIcon
import com.knightindustries.knighttraining.ui.currentLocale
import com.knightindustries.knighttraining.ui.kindNameRes
import com.knightindustries.knighttraining.ui.kindPluralRes
import com.knightindustries.knighttraining.ui.kindOrder
import android.icu.text.Collator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import java.util.UUID

/**
 * "Link a resource to track your time on it": the plan ↔ resource link that's the app's reason to
 * exist (iOS AGENTS.md §2). Always optional: Puzzles or Playing often have no single resource.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResourcePickerField(selectedId: UUID?, onSelect: (Resource?) -> Unit) {
    val application = LocalContext.current.applicationContext as Application
    val resources by produceState<List<Resource>?>(null) { value = AppContainer.from(application).store.allResources() }
    val selected = resources?.firstOrNull { it.id == selectedId }
    var choosing by rememberSaveable { mutableStateOf(false) }

    OutlinedCard(Modifier.fillMaxWidth().clickable { choosing = true }) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            overlineContent = { Text(stringResource(R.string.link_resource)) },
            headlineContent = { Text(selected?.title ?: stringResource(R.string.link_resource_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingContent = selected?.let { { Icon(kindIcon(it.kind.code), contentDescription = null, tint = MaterialTheme.colorScheme.primary) } },
            trailingContent = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null) },
        )
    }

    if (choosing) {
        ResourcePickerSheet(resources, selectedId, onSelect = { onSelect(it); choosing = false }, onDismiss = { choosing = false })
    }
}

/**
 * Link a Resource (iOS `ResourcePickerSheet`): search, kind chips for the kinds the library has,
 * and the library grouped In progress (most recent first), Not started, Completed. "None" unlinks
 * what's linked. Also opened from the running timer's attach button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResourcePickerSheet(selectedId: UUID? = null, onSelect: (Resource?) -> Unit, onDismiss: () -> Unit) {
    val application = LocalContext.current.applicationContext as Application
    val resources by produceState<List<Resource>?>(null) { value = AppContainer.from(application).store.allResources() }
    ResourcePickerSheet(resources, selectedId, onSelect, onDismiss)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ResourcePickerSheet(resources: List<Resource>?, selectedId: UUID?, onSelect: (Resource?) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf<String?>(null) }
    val locale = currentLocale()
    val collator = remember(locale) { Collator.getInstance(locale) }
    val kindNames = kindOrder.associateWith { stringResource(kindPluralRes(it)) }
    // Only kinds the library has: a chip for an empty kind could only lead to an empty list.
    val kinds = resources.orEmpty().map { it.kind.code }.distinct().sortedWith(compareBy(collator) { kindNames[it] ?: it })
    val filtered = resources.orEmpty().filter { resource ->
        (kind == null || resource.kind.code == kind) &&
            (query.isBlank() || resource.title.contains(query.trim(), true) || resource.author?.contains(query.trim(), true) == true)
    }
    val groups = listOf(ResourceStatus.IN_PROGRESS, ResourceStatus.NOT_STARTED, ResourceStatus.COMPLETED).mapNotNull { status ->
        val matching = filtered.filter { it.status() == status }.let { list ->
            if (status == ResourceStatus.IN_PROGRESS) list.sortedByDescending { it.lastAccessedAt } else list.sortedWith(compareBy(collator) { it.title })
        }
        matching.takeIf { it.isNotEmpty() }?.let { status to it }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            Text(stringResource(R.string.link_a_resource), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() })
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text(stringResource(R.string.search_resources)) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            )
            if (kinds.size > 1) {
                LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                    item { FilterChip(selected = kind == null, onClick = { kind = null }, label = { Text(stringResource(R.string.filter_all)) }) }
                    items(kinds) { code ->
                        FilterChip(
                            selected = kind == code,
                            onClick = { kind = if (kind == code) null else code },
                            label = { Text(kindNames[code] ?: code) },
                            leadingIcon = { Icon(kindIcon(code), contentDescription = null, modifier = Modifier.size(18.dp)) },
                        )
                    }
                }
            }
            when {
                resources == null -> Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else -> LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    // Only when something is linked: "None" is how it's unlinked.
                    if (selectedId != null) {
                        item(key = "none") {
                            ListItem(
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                leadingContent = { Icon(Icons.Rounded.Close, contentDescription = null) },
                                headlineContent = { Text(stringResource(R.string.resource_none)) },
                                modifier = Modifier.clickable { onSelect(null) },
                            )
                        }
                    }
                    if (groups.isEmpty()) {
                        item(key = "empty") {
                            val empty = when {
                                query.isNotBlank() || kind != null -> R.string.picker_no_matches
                                else -> R.string.picker_library_empty
                            }
                            Text(
                                stringResource(empty), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(48.dp),
                            )
                        }
                    }
                    groups.forEach { (status, list) ->
                        item(key = "header-$status") {
                            Text(
                                stringResource(statusName(status)), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
                            )
                        }
                        items(list, key = { it.id }) { resource ->
                            ListItem(
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                leadingContent = { ResourceCover(resource, Modifier.width(40.dp)) },
                                headlineContent = { Text(resource.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(stringResource(kindNameRes(resource.kind.code))) },
                                trailingContent = if (resource.id == selectedId) ({ Icon(Icons.Rounded.Check, contentDescription = null) }) else null,
                                modifier = Modifier.semantics { selected = resource.id == selectedId }.clickable { onSelect(resource) },
                            )
                        }
                    }
                }
            }
        }
    }
}
