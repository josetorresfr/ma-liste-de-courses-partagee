package fr.josetorres.listecourses.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import fr.josetorres.listecourses.Household
import fr.josetorres.listecourses.Item
import fr.josetorres.listecourses.MAX_NAME
import fr.josetorres.listecourses.MainViewModel
import fr.josetorres.listecourses.Me
import fr.josetorres.listecourses.R
import fr.josetorres.listecourses.ShoppingList
import fr.josetorres.listecourses.day
import fr.josetorres.listecourses.month
import fr.josetorres.listecourses.plain

@Composable
fun HomeScreen(model: MainViewModel, me: Me, household: Household, open: (String) -> Unit, go: (String) -> Unit) {
    val lists = model.lists.orEmpty().filter { it.archivedAt == null }
    var creating by rememberSaveable { mutableStateOf(false) }
    Page(
        model, stringResource(R.string.home_title, household.name), titleLines = 2,
        note = if (me.administrator) stringResource(R.string.administrator) else null,
        actions = {
            IconAction(R.drawable.ic_history, stringResource(R.string.history)) { go("history") }
            Menu(stringResource(R.string.other_screens), stringResource(R.string.household) to { go("household") }, stringResource(R.string.settings) to { go("settings") })
        },
        button = {
            // Material rend le texte muet pour les lecteurs d'écran : l'icône porte le nom
            ExtendedFloatingActionButton(
                { Text(stringResource(R.string.new_list)) }, { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.new_list)) }, { creating = true },
                containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Notices(model) }
            if (lists.isEmpty()) item {
                Empty(stringResource(R.string.no_list), stringResource(R.string.no_list_hint), Modifier.fillParentMaxHeight(0.7f))
            }
            items(lists, { it.id }) { ListCard(model, it, model.items[it.id].orEmpty()) { open(it.id) } }
        }
    }
    AlertIntroduction(model)
    if (creating) AskName(stringResource(R.string.new_list), stringResource(R.string.create), MAX_NAME, close = { creating = false }) { name ->
        model.act { open(createList(name)) }
    }
}

@Composable
private fun ListCard(model: MainViewModel, list: ShoppingList, items: List<Item>, open: () -> Unit) {
    val bought = items.count { it.bought }
    Card(
        open, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
                Text(list.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (items.isEmpty()) stringResource(R.string.list_nothing) else stringResource(R.string.progress, bought, items.size),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                )
                if (items.isNotEmpty()) LinearProgressIndicator(
                    { bought.toFloat() / items.size }, Modifier.fillMaxWidth().clearAndSetSemantics {},
                    trackColor = MaterialTheme.colorScheme.outlineVariant, drawStopIndicator = {},
                )
            }
            ListMenu(model, list, items)
        }
    }
}

/** Renommer, archiver ou supprimer. Une liste qui contient un achat ne se supprime pas (LIS-5). */
@Composable
fun ListMenu(model: MainViewModel, list: ShoppingList, items: List<Item>, done: () -> Unit = {}) {
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    val close = { asking = null }
    val putAway = { done(); model.act { archive(list.id) } }
    Menu(
        stringResource(R.string.actions_on, list.name),
        stringResource(R.string.rename) to { asking = "rename" },
        stringResource(R.string.archive) to { putAway(); Unit },
        stringResource(R.string.delete) to { asking = if (items.any { it.bought }) "keep" else "delete" },
    )
    when (asking) {
        "rename" -> AskName(stringResource(R.string.rename_list), stringResource(R.string.rename), MAX_NAME, list.name, close) { name ->
            model.act { renameList(list.id, name) }
        }
        "delete" -> Confirm(
            stringResource(R.string.delete_list, list.name), stringResource(R.string.delete_list_hint), stringResource(R.string.delete), close,
        ) {
            done()
            model.act { deleteList(list.id) }
        }
        "keep" -> Confirm(
            stringResource(R.string.archive_instead), stringResource(R.string.archive_instead_hint, list.name),
            stringResource(R.string.archive), close,
        ) { putAway() }
    }
}

/** Les listes archivées, de la plus récente à la plus ancienne, par mois (HIS-2, HIS-4). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryScreen(model: MainViewModel, back: () -> Unit, open: (String) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    val wanted = plain(search)
    val locale = locale()
    val all = model.lists.orEmpty().filter { it.archivedAt != null }.sortedByDescending { it.archivedAt }
    fun shops(list: ShoppingList) = model.items[list.id].orEmpty().mapNotNull { it.store }
    var brand by rememberSaveable { mutableStateOf<String?>(null) }
    var commune by rememberSaveable { mutableStateOf<String?>(null) }
    val visited = all.flatMap(::shops)
    val brands = visited.map { it.name }.distinct().sorted()
    val communes = visited.mapNotNull { it.commune }.distinct().sorted()
    val found = all.filter { list ->
        (brand == null && commune == null) || shops(list).any { (brand == null || it.name == brand) && (commune == null || it.commune == commune) }
    }.filter { list ->
        wanted.isEmpty() || wanted in plain(list.name) || model.items[list.id].orEmpty().any { wanted in plain(it.name) }
    }
    Page(model, stringResource(R.string.history), back) { padding ->
        Column(Modifier.padding(padding)) {
            if (all.isEmpty()) return@Column Empty(stringResource(R.string.no_archive), stringResource(R.string.no_archive_hint))
            OutlinedTextField(
                search, { search = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                placeholder = { Text(stringResource(R.string.search_history)) }, leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                trailingIcon = { if (search.isNotEmpty()) IconAction(R.drawable.ic_close, stringResource(R.string.clear_search)) { search = "" } },
                singleLine = true,
            )
            Filters(brands, brand) { brand = it }
            Filters(communes, commune) { commune = it }
            LazyColumn(Modifier.fillMaxSize()) {
                if (found.isEmpty()) item { Empty(stringResource(R.string.no_result), stringResource(R.string.no_result_hint)) }
                for ((month, lists) in found.groupBy { month(it.archivedAt!!, locale) }) {
                    item(month) { SectionTitle(month) }
                    items(lists, { it.id }) { list ->
                        val items = model.items[list.id].orEmpty()
                        Column(Modifier.fillMaxWidth().clickable { open(list.id) }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(list.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                stringResource(R.string.archived_on, day(list.archivedAt!!, locale)) + " · " +
                                    stringResource(R.string.progress, items.count { it.bought }, items.size),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                            )
                            FlowRow(Modifier.padding(top = 6.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(6.dp)) {
                                for (shop in shops(list).distinctBy { it.brand ?: it.name }) StoreLogo(shop)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Une ligne de choix ; un second appui l'annule. Avec un seul choix, filtrer ne sert à rien. */
@Composable
private fun Filters(names: List<String>, chosen: String?, choose: (String?) -> Unit) {
    if (names.size < 2 && chosen == null) return
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(names) { name -> FilterChip(name == chosen, { choose(name.takeIf { it != chosen }) }, { Text(name) }) }
    }
}
