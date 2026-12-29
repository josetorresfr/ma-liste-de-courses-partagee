package fr.josetorres.listecourses.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.josetorres.listecourses.MainViewModel
import fr.josetorres.listecourses.R
import java.util.Locale

/** La langue affichée : celle choisie dans l'application, sinon celle du téléphone, sinon le français. */
@Composable
fun locale(): Locale = Locale.forLanguageTag(stringResource(R.string.language_code))

@Composable
fun IconAction(icon: Int, label: String, action: () -> Unit) =
    IconButton(action) { Icon(painterResource(icon), label) }

/** L'ossature de chaque écran, avec le bandeau hors ligne (HLG-1). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    model: MainViewModel,
    title: String,
    back: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    button: @Composable () -> Unit = {},
    bottom: @Composable () -> Unit = {},
    titleLines: Int = 1,
    note: String? = null,
    content: @Composable (PaddingValues) -> Unit,
) = Scaffold(
    Modifier.fillMaxSize(),
    topBar = {
        Column {
            TopAppBar(
                {
                    // Sur deux lignes, un texte plus petit tient dans la hauteur de la barre
                    val style = if (titleLines > 1) MaterialTheme.typography.titleMedium else LocalTextStyle.current
                    Column {
                        Text(title, maxLines = titleLines, overflow = TextOverflow.Ellipsis, style = style)
                        if (note != null) Text(
                            note, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,
                        )
                    }
                },
                navigationIcon = { if (back != null) IconAction(R.drawable.ic_back, stringResource(R.string.back), back) },
                actions = actions,
                // La ligne en plus doit tenir aussi quand la personne agrandit les textes de son téléphone
                expandedHeight = TopAppBarDefaults.TopAppBarExpandedHeight.let { if (note == null) it else maxOf(it, with(LocalDensity.current) { 72.sp.toDp() }) },
                colors = TopAppBarDefaults.topAppBarColors(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.surface),
            )
            Offline(model)
        }
    },
    snackbarHost = { SnackbarHost(snackbar) },
    floatingActionButton = button,
    bottomBar = bottom,
    content = content,
)

@Composable
private fun Offline(model: MainViewModel) {
    if (!model.offline) return
    val n = model.waiting
    Text(
        if (n == 0) stringResource(R.string.offline) else pluralStringResource(R.plurals.offline_waiting, n, n),
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 16.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        style = MaterialTheme.typography.labelMedium,
    )
}

@Composable
fun Empty(title: String, hint: String, modifier: Modifier = Modifier) = Column(
    modifier.fillMaxSize().padding(32.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}

@Composable
fun SectionTitle(text: String) = Text(
    text,
    Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 6.dp),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.titleSmall,
)

@Composable
fun ErrorText(message: String?) {
    if (message == null) return
    Text(
        message,
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
fun Confirm(title: String, text: String, action: String, close: () -> Unit, confirmed: () -> Unit) = AlertDialog(
    close,
    { TextButton({ close(); confirmed() }) { Text(action) } },
    dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } },
    title = { Text(title) },
    text = { Text(text) },
)

/** Demande un nom : liste ou foyer. */
@Composable
fun AskName(title: String, action: String, max: Int, start: String = "", close: () -> Unit, named: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(start) }
    val focus = remember { FocusRequester() }
    fun go() {
        if (name.isBlank()) return
        close()
        named(name.trim())
    }
    AlertDialog(
        close,
        { TextButton(::go, enabled = name.isNotBlank()) { Text(action) } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                name, { name = it.take(max) }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(stringResource(R.string.name)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { go() }),
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
    )
}

/** Un menu « ⋮ » : le nom de chaque action et ce qu'elle fait. */
@Composable
fun Menu(label: String, vararg actions: Pair<String, () -> Unit>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(R.drawable.ic_more, label) { open = true }
        DropdownMenu(open, { open = false }) {
            for ((name, action) in actions) DropdownMenuItem({ Text(name) }, { open = false; action() })
        }
    }
}

/** Ce que le serveur n'a pas pu faire (CNF-1, CNF-2, LIS-5). */
@Composable
fun Notices(model: MainViewModel) {
    for ((notice, text) in model.noticeTexts(LocalResources.current)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.medium).padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, Modifier.weight(1f).padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onPrimaryContainer)
            IconAction(R.drawable.ic_close, stringResource(R.string.hide)) { model.act { dismiss(notice) } }
        }
    }
}
