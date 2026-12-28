package fr.josetorres.listecourses.ui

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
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
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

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
                snackbar.showSnackbar("« ${item.name} » supprimé", "Rétablir", duration = androidx.compose.material3.SnackbarDuration.Indefinite)
            }
            if (answer == SnackbarResult.ActionPerformed) model.act { restore(item.id) }
        }
    }

    Page(
        model, list.name, back,
        actions = { if (!archived) ListMenu(model, list, all, back) },
        snackbar = snackbar,
        bottom = { if (!archived) AddBar(::typed) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 16.dp)) {
            item { Notices(model) }
            if (archived) item {
                Banner("Archivée le ${day(list.archivedAt!!)}", "Réactiver") { model.act { reopen(list.id) } }
            } else if (all.isNotEmpty() && toBuy.isEmpty()) item {
                Banner("Tout est acheté.", "Archiver la liste") { back(); model.act { archive(list.id) } } // HIS-6
            }
            if (all.isEmpty()) item {
                Empty(
                    "Liste vide", if (archived) "Aucun article n'y a été ajouté." else "Ajoutez un premier article ci-dessous.",
                    Modifier.fillParentMaxHeight(0.6f),
                )
            }
            for ((title, items) in listOf("À acheter" to toBuy, "Achetés" to bought.sortedByDescending { it.boughtAt })) {
                if (items.isEmpty()) continue
                item(title) { SectionTitle("$title (${items.size})") }
                items(items, { it.id }) { item ->
                    ItemRow(
                        item, twin = !item.bought && names.getValue(plain(item.name)) > 1, fixed = archived,
                        toggle = { model.act { if (item.bought) unbuy(item) else buy(item.id) } }, edit = { editing = item.id },
                    )
                    HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }

    all.find { it.id == editing }?.let { item ->
        EditItem(item, { editing = null }, { editing = null; remove(item) }) { name, quantity, note ->
            editing = null
            model.act { edit(item.id, name, quantity, note) }
        }
    }
    same?.let { name ->
        val twin = toBuy.find { plain(it.name) == plain(name) }
        if (twin == null) {
            same = null
            return@let
        }
        val more = oneMore(twin.quantity)
        AlertDialog( // ART-3
            { same = null },
            { TextButton({ same = null; model.act { edit(twin.id, twin.name, more, twin.note) } }) { Text("Mettre la quantité à $more") } },
            dismissButton = { TextButton({ same = null; model.act { add(list.id, name) } }) { Text("Ajouter quand même") } },
            title = { Text("« ${twin.name} » est déjà dans la liste") },
            text = { Text(twin.quantity?.let { "Quantité actuelle : $it" } ?: "Sans quantité précisée.") },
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

/** Toute la largeur valide l'article, pour une seule main (ART-4). L'état se lit aussi sans la couleur (GEN-6). */
@Composable
private fun ItemRow(item: Item, twin: Boolean, fixed: Boolean, toggle: () -> Unit, edit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(64.dp).toggleable(item.bought, !fixed, Role.Checkbox) { toggle() }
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
                    "Doublon possible".takeIf { twin }, // CNF-4
                    item.boughtAt?.let { "${item.buyerName ?: "Ancien membre"}, ${moment(it)}" },
                )
                for (text in details) Text(text, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (!fixed) IconAction(R.drawable.ic_edit, "Modifier ${item.name}", edit)
    }
}

/** Reste ouverte après chaque ajout, pour en saisir plusieurs à la suite (ART-2). */
@Composable
private fun AddBar(add: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    fun go() {
        if (name.isBlank()) return
        add(name)
        name = ""
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 8.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(12.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                name, { name = it.take(MAX_ITEM) }, Modifier.weight(1f), placeholder = { Text("Ajouter un article") }, singleLine = true,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { go() }),
            )
            Button(::go, Modifier.heightIn(52.dp), name.isNotBlank()) { Icon(painterResource(R.drawable.ic_add), "Ajouter") }
        }
    }
}

@Composable
private fun EditItem(item: Item, close: () -> Unit, delete: () -> Unit, save: (String, String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(item.name) }
    var quantity by rememberSaveable { mutableStateOf(item.quantity.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(item.note.orEmpty()) }
    val words = KeyboardOptions(KeyboardCapitalization.Sentences)
    AlertDialog(
        close,
        { TextButton({ save(name, quantity, note) }, enabled = name.isNotBlank()) { Text("Enregistrer") } },
        dismissButton = { TextButton(delete) { Text("Supprimer", color = MaterialTheme.colorScheme.error) } },
        title = { Text("Modifier l'article") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it.take(MAX_ITEM) }, label = { Text("Nom") }, singleLine = true, keyboardOptions = words)
                OutlinedTextField(quantity, { quantity = it.take(MAX_QUANTITY) }, label = { Text("Quantité") }, singleLine = true)
                OutlinedTextField(note, { note = it.take(MAX_NOTE) }, label = { Text("Note") }, maxLines = 3, keyboardOptions = words)
            }
        },
    )
}
