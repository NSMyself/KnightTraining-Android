package com.knightindustries.knighttraining.feature.resources

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.knightindustries.knighttraining.AppContainer
import com.knightindustries.knighttraining.R
import com.knightindustries.knighttraining.core.analytics.AnalyticsEvent
import com.knightindustries.knighttraining.core.importing.BookSearchModel
import com.knightindustries.knighttraining.core.model.CatalogCourse
import com.knightindustries.knighttraining.core.model.CatalogCourse.LanguageSection
import com.knightindustries.knighttraining.core.model.ResourceKind
import com.knightindustries.knighttraining.ui.currentLocale
import java.util.Locale

/**
 * Add Book, Add Course or Add Article, by [AddFormViewModel.kindCode]. Book: Find a book first,
 * then title, author and cover, the link last (most people adding a book have none to hand).
 * Course: Browse courses, then the details, the link before the cover (a course page fills the
 * rest). Article: the link first, since an article is almost always added from one.
 */
@Composable
fun AddFormScreen(viewModel: AddFormViewModel, onClose: () -> Unit) {
    val kind = viewModel.kindCode
    val title = stringResource(
        when (kind) {
            ResourceKind.BOOK -> R.string.add_book
            ResourceKind.COURSE -> R.string.add_course
            else -> R.string.add_article
        },
    )
    var browsingCatalog by rememberSaveable { mutableStateOf(false) }

    AddResourceScaffold(
        title = title,
        onClose = onClose,
        bottomButton = {
            PinnedPrimaryButton(stringResource(R.string.add_to_library), enabled = viewModel.canSave, busy = viewModel.isSaving) { viewModel.save(onClose) }
        },
    ) {
        when (kind) {
            ResourceKind.BOOK -> {
                ShortcutCard(Icons.Rounded.Search, stringResource(R.string.find_book), stringResource(R.string.find_book_detail)) { viewModel.openBookSearch() }
                SectionHeading(stringResource(R.string.book_details))
                FormField(viewModel.title, { viewModel.title = it }, stringResource(R.string.resource_title), stringResource(R.string.book_title_placeholder))
                FormField(viewModel.author, { viewModel.author = it }, stringResource(R.string.author_optional), stringResource(R.string.author_placeholder))
                CoverRow(viewModel, R.string.add_cover_image, R.string.change_cover_image)
                HorizontalDivider()
                FormLinkField(viewModel, stringResource(R.string.link_optional), showsIcon = false)
            }
            ResourceKind.COURSE -> {
                ShortcutCard(Icons.Rounded.School, stringResource(R.string.browse_courses), stringResource(R.string.browse_courses_detail)) { browsingCatalog = true }
                SectionHeading(stringResource(R.string.course_details))
                FormField(viewModel.title, { viewModel.title = it }, stringResource(R.string.resource_title), stringResource(R.string.course_title_placeholder))
                FormField(viewModel.author, { viewModel.author = it }, stringResource(R.string.instructor_optional), stringResource(R.string.instructor_placeholder))
                FormLinkField(viewModel, stringResource(R.string.link_optional), showsIcon = false)
                CoverRow(viewModel, R.string.add_cover_image, R.string.change_cover_image)
            }
            else -> {
                FormLinkField(viewModel, stringResource(R.string.article_link), showsIcon = true, hint = stringResource(R.string.article_link_hint))
                HorizontalDivider()
                SectionHeading(stringResource(R.string.article_details))
                FormField(viewModel.title, { viewModel.title = it }, stringResource(R.string.resource_title), stringResource(R.string.article_title_placeholder))
                FormField(viewModel.author, { viewModel.author = it }, stringResource(R.string.author_optional), stringResource(R.string.author_placeholder))
                CoverRow(viewModel, R.string.add_image, R.string.change_image)
            }
        }
    }

    viewModel.bookSearch?.let { search ->
        FindBookSheet(search, onPick = { viewModel.applyBookPick(it.toPick()) }, onDismiss = viewModel::closeBookSearch)
    }
    if (browsingCatalog) {
        CatalogSheet(viewModel) {
            browsingCatalog = false
            // Courses are saved as they're tapped: closing the catalog after adding any means done.
            if (viewModel.addedByCourseId.isNotEmpty()) onClose()
        }
    }
}

@Composable
private fun FormLinkField(viewModel: AddFormViewModel, label: String, showsIcon: Boolean, hint: String? = null) {
    LinkField(
        value = viewModel.url,
        onValueChange = viewModel::updateUrl,
        label = label,
        showsIcon = showsIcon,
        supporting = when {
            viewModel.isFetching -> ({ FetchingDetails() })
            hint != null -> ({ Text(hint) })
            else -> null
        },
        onPaste = viewModel::paste,
        onCommit = viewModel::fetchIfNeeded,
    )
}

/** The cover row: thumbnail, "Add cover image" / "Change cover image" over "Optional"; the whole row opens the picker. */
@Composable
private fun CoverRow(viewModel: AddFormViewModel, addLabel: Int, changeLabel: Int) {
    val hasImage = viewModel.imageUrl != null
    CoverImagePicker(viewModel.imageUrl, viewModel.kindCode, onChange = viewModel::setCover) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(if (hasImage) changeLabel else addLabel), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.optional), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(if (hasImage) Icons.Rounded.Autorenew else Icons.Rounded.AddCircleOutline, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}

/**
 * Find a book (iOS `BookSearchSheet`): title, author or ISBN; three characters at least. Picking
 * fills the form; nothing is saved until Add to Library.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FindBookSheet(model: BookSearchModel, onPick: (BookSearchModel.Result) -> Unit, onDismiss: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf(model.query) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            Text(stringResource(R.string.find_book), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() })
            OutlinedTextField(
                value = query,
                onValueChange = { query = it; model.updateQuery(it) },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.book_search_placeholder)) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = if (state.isSearching) ({ CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }) else null,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp).focusRequester(focus),
            )
            if (state.results.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.isbnFoundNothing) {
                        Text(stringResource(R.string.no_book_with_isbn), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                        Text(stringResource(R.string.no_book_with_isbn_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    } else {
                        Text(
                            stringResource(if (state.hasSearched) R.string.no_books_found else R.string.book_search_prompt),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.results, key = { it.id }) { result ->
                        Row(
                            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp))
                                .clickable { onPick(result) }.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            CoverThumbnail(result.coverUrl, ResourceKind.BOOK, Modifier.width(44.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(result.title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                if (result.authors.isNotEmpty()) {
                                    Text(listText(result.authors), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** "A, B and C", in the app's language (iOS `formatted(.list(type: .and))`). */
@Composable
private fun listText(items: List<String>): String {
    val locale = currentLocale()
    return remember(items, locale) { android.icu.text.ListFormatter.getInstance(locale).format(items) }
}

/**
 * Browse courses (iOS's catalog sheet): ChessMood or Chessable (remembered), search, and a tap
 * that adds a course or, tapped again, takes it back out. Done closes it; having added any also
 * closes Add Course.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CatalogSheet(viewModel: AddFormViewModel, onDone: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { viewModel.loadCatalog() }
    val platform by viewModel.catalogProvider.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val courses = viewModel.courses

    ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxSize().imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.browse_courses), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
                TextButton(onClick = onDone) { Text(stringResource(R.string.done)) }
            }
            Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.provider), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf(CatalogCourse.CHESSMOOD to "ChessMood", CatalogCourse.CHESSABLE to "Chessable").forEach { (code, name) ->
                        FilterChip(
                            selected = platform == code,
                            onClick = { viewModel.pickProvider(code) },
                            label = { Text(name) },
                            leadingIcon = { Icon(Icons.Rounded.School, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        )
                    }
                }
                if (platform == CatalogCourse.CHESSMOOD) {
                    Text(
                        stringResource(R.string.chessmood_learn_more),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(role = Role.Button) {
                            AppContainer.from(context.applicationContext as Application).track(AnalyticsEvent.CHESSMOOD_AFFILIATE_LINK_TAPPED)
                            openLink(context, CatalogCourse.CHESSMOOD_REFERRAL_URL)
                        }.padding(vertical = 4.dp),
                    )
                }
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text(stringResource(R.string.search_catalog)) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            )
            if (viewModel.isCatalogSyncing && !courses.isNullOrEmpty()) {
                Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.checking_for_updates), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val shown = courses.orEmpty().filter {
                it.platform == platform && (query.isBlank() || it.title.contains(query.trim(), true) || it.author?.contains(query.trim(), true) == true)
            }
            when {
                courses == null || (courses.isEmpty() && viewModel.isCatalogSyncing) ->
                    Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                shown.isEmpty() -> Text(
                    stringResource(if (query.isBlank()) R.string.no_courses_yet else R.string.picker_no_matches),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(48.dp),
                )
                else -> {
                    val language = currentLocale()
                    val sections = if (platform == CatalogCourse.CHESSABLE) CatalogCourse.languageSections(shown, language.toLanguageTag()) else listOf(LanguageSection.Other to shown)
                    LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        sections.forEach { (section, list) ->
                            if (sections.size > 1) {
                                item(key = "section-$section") {
                                    Text(sectionTitle(section, language), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
                                }
                            }
                            items(list, key = { it.id }) { course -> CatalogRow(course, added = course.id in viewModel.addedByCourseId, enabled = !viewModel.isTogglingCourse) { viewModel.toggleCourse(course) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogRow(course: CatalogCourse, added: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(14.dp))
            // Added or not, like a checkbox: a second tap takes the course back out.
            .toggleable(value = added, enabled = enabled, role = Role.Checkbox, onValueChange = { onClick() })
            .padding(12.dp)
            .alpha(if (added) 0.6f else 1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CoverThumbnail(course.imageUrl, ResourceKind.COURSE, Modifier.width(44.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(course.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            course.author?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Icon(if (added) Icons.Rounded.CheckCircle else Icons.Rounded.AddCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}

/** "In Spanish", "In English" (the language named in the app's own), or "Other languages". */
@Composable
private fun sectionTitle(section: LanguageSection, appLocale: Locale): String = when (section) {
    is LanguageSection.Preferred -> stringResource(R.string.language_section_language, Locale.forLanguageTag(section.code).getDisplayLanguage(appLocale))
    LanguageSection.English -> stringResource(R.string.language_section_language, Locale.ENGLISH.getDisplayLanguage(appLocale))
    LanguageSection.Other -> stringResource(R.string.language_section_other)
}
