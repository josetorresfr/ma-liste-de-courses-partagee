package fr.josetorres.listecourses.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import fr.josetorres.listecourses.Item
import fr.josetorres.listecourses.MAX_ITEM
import fr.josetorres.listecourses.MAX_NOTE
import fr.josetorres.listecourses.MAX_QUANTITY
import fr.josetorres.listecourses.MainViewModel
import fr.josetorres.listecourses.R
import fr.josetorres.listecourses.ShoppingList
import fr.josetorres.listecourses.day
import fr.josetorres.listecourses.moment
import fr.josetorres.listecourses.oneMore
import fr.josetorres.listecourses.plain
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun ListScreen(model: MainViewModel, list: ShoppingList, back: () -> Unit) {
    val all = model.items[list.id].orEmpty()
    val (bought, toBuy) = all.partition { it.bought }
    val archived = list.archivedAt != null
    val names = toBuy.groupingBy { plain(it.name) }.eachCount()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var same by rememberSaveable { mutableStateOf<String?>(null) }
    var store by rememberSaveable { mutableStateOf<String?>(null) }
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val words = LocalResources.current
    val locale = locale()

    // Pas les noms des actions de Library : dans « model.act { … } », ces fonctions-ci passeraient avant elles
    fun typed(typed: String) {
        val name = typed.trim()
        // Relu à chaque ajout : cette fonction peut dater d'un affichage précédent
        val known = model.items[list.id].orEmpty().any { !it.bought && plain(it.name) == plain(name) }
        if (known) same = name else model.act { add(list.id, name) }
    }

    fun remove(item: Item) {
        model.act { delete(item) }
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val answer = withTimeoutOrNull(5_000) { // ART-6
                snackbar.showSnackbar(words.getString(R.string.item_deleted, item.name), words.getString(R.string.restore), duration = SnackbarDuration.Indefinite)
            }
            if (answer == SnackbarResult.ActionPerformed) model.act { restore(item.id) }
        }
    }

    fun say(text: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(text)
        }
    }

    // La liste vient d'être classée sous nos yeux, par notre achat ou par celui d'un autre (HIS-6)
    var before by remember { mutableStateOf(archived) }
    LaunchedEffect(archived) {
        val filed = archived && !before && list.archivedAuto
        before = archived
        if (!filed) return@LaunchedEffect
        snackbar.currentSnackbarData?.dismiss()
        val answer = snackbar.showSnackbar(
            words.getString(R.string.all_bought_archived), words.getString(R.string.undo), duration = SnackbarDuration.Long,
        )
        if (answer == SnackbarResult.ActionPerformed) model.act { reopen(list.id) }
    }

    val scroll = rememberLazyListState()
    all.find { it.id == choosing && it.bought }?.let { item -> return StorePicker(model, item) { choosing = null } }
    Page(
        model, list.name, back,
        actions = { if (!archived) ListMenu(model, list, all, back) },
        snackbar = snackbar,
        bottom = { if (!archived) AddBar(::typed, ::say) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), scroll, contentPadding = PaddingValues(bottom = 16.dp)) {
            item { Notices(model) }
            if (archived) item {
                Banner(stringResource(R.string.archived_on, day(list.archivedAt!!, locale)), stringResource(R.string.reopen)) { model.act { reopen(list.id) } }
            } else if (all.isNotEmpty() && toBuy.isEmpty()) item {
                Banner(stringResource(R.string.all_bought), stringResource(R.string.archive_list)) { back(); model.act { archive(list.id) } } // Réactivée par quelqu'un
            }
            if (all.isEmpty()) item {
                Empty(
                    stringResource(R.string.empty_list), stringResource(if (archived) R.string.empty_list_archived else R.string.empty_list_hint),
                    Modifier.fillParentMaxHeight(0.6f),
                )
            }
            for ((title, items) in listOf(R.string.to_buy to toBuy, R.string.bought to bought.sortedByDescending { it.boughtAt })) {
                if (items.isEmpty()) continue
                item(title) { SectionTitle(stringResource(title, items.size)) }
                items(items, { it.id }) { item ->
                    ItemRow(
                        item, twin = !item.bought && names.getValue(plain(item.name)) > 1, fixed = archived,
                        searching = item.purchaseId in model.searching,
                        toggle = { if (item.bought) model.act { unbuy(item) } else model.buy(item) }, edit = { editing = item.id },
                        store = { store = item.id },
                    )
                    HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }

    all.find { it.id == editing }?.let { item ->
        EditItem(item, { editing = null }, { editing = null; remove(item) }, { editing = null; choosing = item.id }) { name, quantity, note ->
            editing = null
            model.act { edit(item.id, name, quantity, note) }
        }
    }
    all.find { it.id == store && it.bought }?.let { item -> StoreDialog(item, { store = null }) { store = null; choosing = item.id } }
    LocationIntroduction(model)
    model.question?.let { question -> if (!model.explaining) QuestionDialog(question) { model.reply(question, it) } }
    same?.let { name ->
        val twin = toBuy.find { plain(it.name) == plain(name) }
        if (twin == null) {
            same = null
            return@let
        }
        val more = oneMore(twin.quantity)
        AlertDialog( // ART-3
            { same = null },
            { TextButton({ same = null; model.act { edit(twin.id, twin.name, more, twin.note) } }) { Text(stringResource(R.string.set_quantity, more)) } },
            dismissButton = { TextButton({ same = null; model.act { add(list.id, name) } }) { Text(stringResource(R.string.add_anyway)) } },
            title = { Text(stringResource(R.string.already_listed, twin.name)) },
            text = { Text(twin.quantity?.let { stringResource(R.string.current_quantity, it) } ?: stringResource(R.string.no_quantity)) },
        )
    }
}

@Composable
private fun Banner(text: String, action: String, done: () -> Unit) = Surface(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    MaterialTheme.shapes.medium, MaterialTheme.colorScheme.primaryContainer,
) {
    Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f))
        TextButton(done) { Text(action) }
    }
}

/**
 * Toute la largeur valide l'article, pour une seule main (ART-4). L'état se lit aussi sans la couleur (GEN-6).
 * Un appui long montre le magasin (MAG-9) ; dans l'historique, un appui simple suffit.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemRow(
    item: Item, twin: Boolean, fixed: Boolean, searching: Boolean, toggle: () -> Unit, edit: () -> Unit, store: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(64.dp)
                .combinedClickable(
                    enabled = !fixed || item.bought, role = if (fixed) Role.Button else Role.Checkbox,
                    onLongClickLabel = stringResource(R.string.store_see), onLongClick = if (item.bought) store else null,
                    onClick = if (fixed) store else toggle,
                )
                .semantics { toggleableState = if (item.bought) ToggleableState.On else ToggleableState.Off }
                .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = if (fixed) 16.dp else 0.dp),
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(if (item.bought) R.drawable.ic_done else R.drawable.ic_circle), null,
                tint = if (item.bought) colors.primary else colors.onSurfaceVariant,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    listOfNotNull(item.name, item.quantity).joinToString(" · "),
                    color = if (item.bought) colors.onSurfaceVariant else colors.onSurface,
                    textDecoration = if (item.bought) TextDecoration.LineThrough else null,
                    style = MaterialTheme.typography.bodyLarge,
                )
                val details = listOfNotNull(
                    item.note,
                    stringResource(R.string.possible_double).takeIf { twin }, // CNF-4
                    item.boughtAt?.let { "${item.buyerName ?: stringResource(R.string.former_member)}, ${moment(it, locale())}" },
                )
                for (text in details) Text(text, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                if (item.bought) when {
                    item.store != null -> StoreMark(item.store)
                    else -> Text(
                        stringResource(if (searching) R.string.store_searching else R.string.store_unknown),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        if (!fixed) IconAction(R.drawable.ic_edit, stringResource(R.string.edit_named, item.name), edit)
    }
}

/** Reste ouverte après chaque ajout, pour en saisir plusieurs à la suite (ART-2). L'article peut aussi être dicté (ART-7). */
@Composable
private fun AddBar(add: (String) -> Unit, say: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    fun go() {
        if (name.isBlank()) return
        add(name)
        name = ""
    }
    val dictation = rememberDictation(add, say)
    val switch = dictationSwitch(dictation, say)
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 8.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(12.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                // Un texte commencé au clavier revient après l'écoute
                if (dictation.listening) dictation.partial else name, { name = it.take(MAX_ITEM) }, Modifier.weight(1f),
                readOnly = dictation.listening, singleLine = true,
                placeholder = {
                    val hint = if (dictation.ready) R.string.listening else if (dictation.listening) R.string.one_moment else R.string.add_item
                    Text(stringResource(hint), maxLines = 1)
                },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { go() }),
            )
            if (dictation.available) FilledIconToggleButton(dictation.listening, { switch() }, Modifier.size(48.dp)) {
                Icon(painterResource(R.drawable.ic_mic), stringResource(if (dictation.listening) R.string.stop_listening else R.string.dictate))
            }
            Button(::go, Modifier.heightIn(52.dp), name.isNotBlank() && !dictation.listening) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add)) }
        }
    }
}

@Composable
private fun EditItem(item: Item, close: () -> Unit, delete: () -> Unit, store: () -> Unit, save: (String, String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(item.name) }
    var quantity by rememberSaveable { mutableStateOf(item.quantity.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(item.note.orEmpty()) }
    val words = KeyboardOptions(KeyboardCapitalization.Sentences)
    AlertDialog(
        close,
        { TextButton({ save(name, quantity, note) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(delete) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
        title = { Text(stringResource(R.string.edit_item)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it.take(MAX_ITEM) }, label = { Text(stringResource(R.string.name)) }, singleLine = true, keyboardOptions = words)
                OutlinedTextField(quantity, { quantity = it.take(MAX_QUANTITY) }, label = { Text(stringResource(R.string.quantity)) }, singleLine = true)
                OutlinedTextField(note, { note = it.take(MAX_NOTE) }, label = { Text(stringResource(R.string.note)) }, maxLines = 3, keyboardOptions = words)
                if (item.bought) TextButton(store) { Text(stringResource(if (item.store == null) R.string.store_choose else R.string.store_change_long)) }
            }
        },
    )
}
