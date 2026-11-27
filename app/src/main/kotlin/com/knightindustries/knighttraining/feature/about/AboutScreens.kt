package com.knightindustries.knighttraining.feature.about

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.knightindustries.knighttraining.R
import com.mikepenz.aboutlibraries.Libs
import com.mikepenz.aboutlibraries.entity.Library
import com.mikepenz.aboutlibraries.util.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator

/**
 * The people who helped shape Knight Training (iOS `ThankYouSheet`), opened from Profile › About.
 * Names are shown exactly as written, never translated.
 */
object ThankYou {
    /** Kept alphabetical by the sort below, so a new name can go anywhere in the list. */
    val names: List<String> = listOf(
        "Alexander Su",
        "Anand",
        "Eduardo Marques",
        "Maurits van der Meer",
        "Nuno Gonçalves",
        "Rodrigo Fuentealba Cartes",
        "Ryan M. Thomas",
        "Sérgio Cruz",
        "Susana Ferreira",
        "Tomas Kapitanchuk",
    ).sortedWith(Collator.getInstance())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThankYouScreen(onBack: () -> Unit) {
    AboutScaffold(title = stringResource(R.string.thank_you), onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.thank_you_body),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                ThankYou.names.forEachIndexed { index, name ->
                    if (index > 0) HorizontalDivider()
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        headlineContent = { Text(name) },
                    )
                }
            }
        }
    }
}

/**
 * Every third-party library in the app and the notice its license asks to travel with it (iOS
 * `OpenSourceLicensesSheet`). iOS keeps three MIT notices by hand; here the list is generated at
 * build time by the AboutLibraries plugin from each dependency's POM, transitive ones included, so
 * it can't drift from what's actually shipped. Most are Apache 2.0, whose NOTICE the full text
 * carries. Legal text is shown verbatim, untranslated; only the screen's own words are.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenSourceLicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val libraries by produceState<List<Library>?>(null) {
        value = withContext(Dispatchers.IO) {
            val collator = Collator.getInstance()
            Libs.Builder().withContext(context.applicationContext).build().libraries.sortedWith { a, b -> collator.compare(a.name, b.name) }
        }
    }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }

    AboutScaffold(title = stringResource(R.string.open_source_licenses), onBack = onBack) { padding ->
        val list = libraries
        if (list == null) {
            Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(list, key = { it.uniqueId }) { library ->
                    ListItem(
                        headlineContent = { Text(library.name) },
                        supportingContent = {
                            Text(listOfNotNull(library.artifactVersion, library.licenses.joinToString { it.spdxId ?: it.name }.ifEmpty { null }).joinToString(" · "))
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { openId = library.uniqueId },
                    )
                }
            }
        }
    }

    libraries?.firstOrNull { it.uniqueId == openId }?.let { library ->
        LicenseSheet(library, onDismiss = { openId = null })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LicenseSheet(library: Library, onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val source = library.scm?.url?.takeIf { it.startsWith("http") } ?: library.website
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(library.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            library.licenses.forEach { license ->
                Text(license.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                val text = license.licenseContent?.trim()
                if (text.isNullOrEmpty()) {
                    license.url?.let { url -> TextButton(onClick = { uriHandler.openUri(url) }) { Text(url) } }
                } else {
                    SelectionContainer { Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                }
            }
            if (source != null) {
                TextButton(onClick = { uriHandler.openUri(source) }) { Text(stringResource(R.string.view_source)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AboutScaffold(title: String, onBack: () -> Unit, content: @Composable (PaddingValues) -> Unit) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back)) } },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
        content = content,
    )
}
