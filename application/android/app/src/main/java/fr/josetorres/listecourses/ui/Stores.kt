package fr.josetorres.listecourses.ui

import android.Manifest
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import fr.josetorres.listecourses.Item
import fr.josetorres.listecourses.MainViewModel
import fr.josetorres.listecourses.Question
import fr.josetorres.listecourses.R
import fr.josetorres.listecourses.Shop
import fr.josetorres.listecourses.sameTrip

private val logos = HashMap<String, ImageBitmap?>()

/** Le logo d'une enseigne : assets/logos/<identifiant>.webp. En ajouter un suffit pour qu'il s'affiche. */
@Composable
private fun logo(brand: String?): ImageBitmap? {
    val assets = LocalContext.current.assets
    return remember(brand) {
        if (brand == null) null
        else logos.getOrPut(brand) {
            runCatching { assets.open("logos/$brand.webp").use(BitmapFactory::decodeStream).asImageBitmap() }.getOrNull()
        }
    }
}

/** Toujours sur fond blanc : lisible aussi avec le thème sombre (GEN-10). Sans logo, l'initiale (MAG-9). */
@Composable
fun StoreLogo(shop: Shop, large: Boolean = false) {
    val image = logo(shop.brand)
    if (image != null) {
        Image(
            image, shop.name,
            Modifier.background(Color.White, RoundedCornerShape(4.dp)).padding(3.dp).height(if (large) 32.dp else 20.dp).widthIn(max = 72.dp),
            contentScale = ContentScale.Fit,
        )
    } else {
        Box(
            Modifier.size(if (large) 38.dp else 26.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape).clearAndSetSemantics { contentDescription = shop.name },
            Alignment.Center,
        ) {
            Text(shop.name.take(1).uppercase(), color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** Le logo suivi de la commune. L'initiale seule ne dirait pas l'enseigne : son nom s'écrit alors aussi. */
@Composable
fun StoreMark(shop: Shop, modifier: Modifier = Modifier) = Row(
    modifier.padding(vertical = 2.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    StoreLogo(shop)
    val text = if (logo(shop.brand) == null) shop.title else shop.commune.orEmpty()
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun StoreRow(shop: Shop, pick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = pick).heightIn(56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Box(Modifier.width(78.dp), Alignment.Center) { StoreLogo(shop, large = true) }
    Column {
        Text(shop.title, style = MaterialTheme.typography.bodyLarge)
        shop.address?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
    }
}

/** Nom complet et adresse (MAG-9), avec la correction (MAG-7). */
@Composable
fun StoreDialog(item: Item, close: () -> Unit, change: () -> Unit) = AlertDialog(
    close,
    { TextButton(change) { Text(if (item.store == null) "Choisir le magasin" else "Changer") } },
    dismissButton = { TextButton(close) { Text("Fermer") } },
    title = { Text(item.store?.title ?: "Magasin non précisé") },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val shop = item.store
            if (shop == null) Text("« ${item.name} » a été acheté sans magasin reconnu.")
            else {
                StoreLogo(shop, large = true)
                Text(shop.address ?: "Adresse inconnue")
                Text(
                    if (item.storeManual) "Choisi à la main" else "Reconnu par la position",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    },
)

/** Dans quel magasin êtes-vous ? (MAG-4) Un appui à côté ne répond pas à la place de la personne. */
@Composable
fun QuestionDialog(question: Question, reply: (Shop?) -> Unit) = AlertDialog(
    { reply(null) },
    { TextButton({ reply(null) }) { Text("Aucun de ceux-là") } },
    title = { Text("Dans quel magasin êtes-vous ?") },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for (shop in question.shops) StoreRow(shop) { reply(shop) }
        }
    },
    properties = DialogProperties(dismissOnClickOutside = false),
)

/** Au premier achat, avant la demande d'Android (MAG-10). */
@Composable
fun LocationIntroduction(model: MainViewModel) {
    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) { model.locationAnswered() }
    if (!model.explaining) return
    AlertDialog(
        model::explained,
        { TextButton({ model.explained(); ask.launch(LOCATION) }) { Text("Continuer") } },
        dismissButton = { TextButton(model::explained) { Text("Non merci") } },
        title = { Text("Reconnaître le magasin ?") },
        text = {
            Text(
                "Au moment d'un achat, l'application peut utiliser votre position précise pour noter le magasin et afficher son logo. " +
                    "Les autres membres voient le magasin, jamais votre position. Vous pouvez aussi choisir le magasin à la main.",
            )
        },
    )
}

/** Android demande les deux ensemble pour proposer la position précise. */
val LOCATION = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

/** Un écran à part entière, à la place de la liste. */
@Composable
fun StorePicker(model: MainViewModel, item: Item, close: () -> Unit) {
    val all = model.items.values.flatten()
    val same = sameTrip(item, all)
    var typed by rememberSaveable { mutableStateOf("") }
    var extend by rememberSaveable { mutableStateOf(same.any { it.store == null }) }
    var writing by rememberSaveable { mutableStateOf(false) }
    var found by remember { mutableStateOf(emptyList<Shop>()) }
    LaunchedEffect(typed) { found = model.suggestions(typed) }
    fun choose(shop: Shop?) {
        close()
        model.choose(if (extend) same + item else listOf(item), shop)
    }

    BackHandler(onBack = close)
    Page(model, "Magasin de « ${item.name} »", close) { padding ->
        Column(Modifier.padding(padding).imePadding()) {
            if (same.isNotEmpty()) Extend(same.size, item, extend) { extend = it }
            if (writing) return@Column Written(typed) { choose(it) }
            OutlinedTextField(
                typed, { typed = it.take(80) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                placeholder = { Text("Enseigne ou commune") }, leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) }, singleLine = true,
            )
            // Sans recherche : à proximité, puis les magasins où le foyer est déjà allé
            val known = if (typed.isBlank()) all.filter { it.store != null }.sortedByDescending { it.boughtAt }.map { it.store!! }.distinctBy { it.title }.take(20)
            else emptyList()
            LazyColumn(contentPadding = PaddingValues(bottom = 48.dp)) {
                if (typed.isBlank() && found.isNotEmpty()) item { SectionTitle("À proximité") }
                items(found) { StoreRow(it) { choose(it) } }
                if (known.isNotEmpty()) item { SectionTitle("Vos magasins") }
                items(known) { StoreRow(it) { choose(it) } }
                item {
                    Column(Modifier.padding(8.dp)) {
                        TextButton({ writing = true }) { Text("Saisir un autre magasin") }
                        if (item.store != null) TextButton({ choose(null) }) { Text("Magasin non précisé") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Extend(count: Int, item: Item, on: Boolean, change: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = change).padding(horizontal = 16.dp, vertical = 8.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Checkbox(on, null)
    val others = if (count == 1) "à l'autre article acheté" else "aux $count autres articles achetés"
    Text("Appliquer aussi $others par ${item.buyerName ?: "la même personne"} ce jour-là")
}

/** Un magasin absent du répertoire (MAG-7). */
@Composable
private fun ColumnScope.Written(start: String, done: (Shop) -> Unit) {
    var name by rememberSaveable { mutableStateOf(start) }
    var commune by rememberSaveable { mutableStateOf("") }
    val words = KeyboardOptions(KeyboardCapitalization.Words)
    Column(Modifier.weight(1f).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth(), label = { Text("Nom du magasin") }, singleLine = true, keyboardOptions = words)
        OutlinedTextField(commune, { commune = it.take(80) }, Modifier.fillMaxWidth(), label = { Text("Commune") }, singleLine = true, keyboardOptions = words)
        Button(
            { done(Shop(name = name.trim(), commune = commune.trim())) }, Modifier.fillMaxWidth().heightIn(52.dp),
            name.isNotBlank() && commune.isNotBlank(),
        ) { Text("Enregistrer") }
    }
}
