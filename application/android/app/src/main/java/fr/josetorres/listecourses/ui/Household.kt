package fr.josetorres.listecourses.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import fr.josetorres.listecourses.BuildConfig
import fr.josetorres.listecourses.MAX_NAME
import fr.josetorres.listecourses.MainViewModel
import fr.josetorres.listecourses.Me
import org.json.JSONObject

@Composable
private fun Form(model: MainViewModel, title: String, back: () -> Unit, content: @Composable () -> Unit) = Page(model, title, back) { padding ->
    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        ErrorText(model.error)
        content()
    }
}

@Composable
fun HouseholdScreen(model: MainViewModel, me: Me, back: () -> Unit) {
    val household = me.household ?: return
    val context = LocalContext.current
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    val close = { asking = null }

    fun invite() = model.online("POST", "/household/invitations") {
        val text = "Rejoignez notre liste de courses : ouvrez « Ma liste de courses » et saisissez le code " +
            "${it.getString("code")}. Il est valable 7 jours, pour une seule personne."
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, "Envoyer l'invitation"))
    }

    Form(model, "Foyer", back) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(household.name, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            if (me.administrator) TextButton({ asking = "rename" }) { Text("Renommer") }
        }
        for (member in household.members) {
            Row(Modifier.heightIn(56.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (member.id == me.id) "${member.name} (vous)" else member.name, style = MaterialTheme.typography.bodyLarge)
                    if (member.administrator) Text("Administrateur", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (me.administrator && member.id != me.id) Menu(
                    "Actions sur ${member.name}",
                    "Désigner administrateur" to { asking = "promote ${member.id}" },
                    "Retirer du foyer" to { asking = "remove ${member.id}" },
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (me.administrator) Button(::invite, Modifier.fillMaxWidth().heightIn(52.dp), !model.busy) { Text("Inviter une personne") }
        else Text("L'administrateur du foyer invite les nouveaux membres.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton({ asking = "leave" }, Modifier.fillMaxWidth().heightIn(52.dp), !model.busy) { Text("Quitter le foyer") }
    }

    val chosen = household.members.find { it.id == asking?.substringAfter(' ') }
    when (asking?.substringBefore(' ')) {
        "rename" -> AskName("Renommer le foyer", "Renommer", MAX_NAME, household.name, close) {
            model.online("PATCH", "/household", JSONObject().put("name", it))
        }
        "promote" -> if (chosen != null) Confirm(
            "Désigner ${chosen.name} ?", "Vous ne serez plus administrateur du foyer.", "Désigner", close,
        ) { model.online("PUT", "/household/administrator", JSONObject().put("member_id", chosen.id)) }
        "remove" -> if (chosen != null) Confirm(
            "Retirer ${chosen.name} ?", "Cette personne ne verra plus les listes du foyer. Ses achats restent dans l'historique.", "Retirer", close,
        ) { model.online("DELETE", "/household/members/${chosen.id}") }
        "leave" -> Confirm(
            "Quitter le foyer ?", "Vous ne verrez plus ses listes. Pour revenir, il faudra un nouveau code d'invitation.", "Quitter", close,
        ) { model.online("DELETE", "/household/members/${me.id}") }
    }
}

/** Couper la localisation (MAG-11), ou l'autoriser après un refus. */
@Composable
private fun LocationSettings(model: MainViewModel) {
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        model.locationAnswered()
        // Après deux refus, Android ne pose plus la question : seuls ses réglages le permettent
        val asks = (context as? Activity)?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) ?: true
        if (!model.locationAllowed && !asks) {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        }
    }
    Toggle("Reconnaître le magasin", model.locationWanted, "Utilise la position du téléphone, seulement au moment d'un achat.", change = model::wantLocation)
    if (model.locationWanted && !model.locationAllowed) {
        Text("La position précise n'est pas autorisée : le magasin se choisit à la main.", color = muted)
        OutlinedButton({ ask.launch(LOCATION) }, Modifier.fillMaxWidth().heightIn(52.dp)) { Text("Autoriser la position précise") }
    }
    Text(
        if (model.storeCount == 0) "Le répertoire des magasins n'est pas encore reçu."
        else "%,d magasins connus. © les contributeurs d'OpenStreetMap.".format(java.util.Locale.FRENCH, model.storeCount),
        color = muted,
    )
}

@Composable
private fun Toggle(title: String, on: Boolean, detail: String? = null, enabled: Boolean = true, change: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, enabled, Role.Switch, onValueChange = change).heightIn(48.dp).padding(vertical = 4.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (detail != null) Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(on, null, enabled = enabled)
}

/** Chaque type se coupe à part (NOT-6). Le choix vaut pour tous les téléphones de la personne. */
@Composable
private fun AlertSettings(model: MainViewModel, me: Me) {
    val context = LocalContext.current
    Text("Me prévenir quand un autre membre", style = MaterialTheme.typography.titleMedium)
    for ((key, title, on) in listOf(
        Triple("lists", "Crée une liste", me.wanted.lists),
        Triple("items", "Ajoute un article", me.wanted.items),
        Triple("purchases", "Achète un article", me.wanted.purchases),
    )) Toggle(title, on, enabled = !model.busy) { model.online("PATCH", "/me/notifications", JSONObject().put(key, it)) }
    if (!model.alertsAllowed) {
        Text("Ce téléphone n'autorise pas les notifications de l'application.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(
            {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            },
            Modifier.fillMaxWidth().heightIn(52.dp),
        ) { Text("Autoriser les notifications") }
    }
}

/** Avant la demande d'Android (NOT-8), qui n'existe que depuis Android 13. */
@Composable
fun AlertIntroduction(model: MainViewModel) {
    val ask = rememberLauncherForActivityResult(RequestPermission()) { model.alertsAnswered() }
    if (Build.VERSION.SDK_INT < 33 || !model.alertsAvailable || model.alertsAllowed || model.alertsExplained) return
    AlertDialog(
        model::alertsExplained,
        { TextButton({ model.alertsExplained(); ask.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Continuer") } },
        dismissButton = { TextButton(model::alertsExplained) { Text("Non merci") } },
        title = { Text("Suivre les courses du foyer ?") },
        text = {
            Text(
                "Une notification peut vous dire qu'un membre a créé une liste, ajouté un article ou fait un achat. " +
                    "Chaque type se coupe dans les réglages. Leur texte passe par Google.",
            )
        },
    )
}

@Composable
fun SettingsScreen(model: MainViewModel, me: Me, back: () -> Unit) {
    val context = LocalContext.current
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    val close = { asking = null }
    Form(model, "Réglages", back) {
        Text(me.name, style = MaterialTheme.typography.headlineSmall)
        Text("Votre prénom et votre identifiant se changent chez l'administrateur du serveur.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        LocationSettings(model)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (model.alertsAvailable) {
            AlertSettings(model, me)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        OutlinedButton({ asking = "out" }, Modifier.fillMaxWidth().heightIn(52.dp), !model.busy) { Text("Se déconnecter") }
        TextButton({ asking = "delete" }, enabled = !model.busy) { Text("Supprimer mon compte", color = MaterialTheme.colorScheme.error) }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text("Version ${BuildConfig.VERSION_NAME}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ asking = "legal" }) { Text("Licences") }
    }
    when (asking) {
        "out" -> Confirm(
            "Se déconnecter ?",
            if (model.waiting == 0) "Vos listes restent sur le serveur."
            else "${model.waiting} modification(s) pas encore envoyée(s) seront perdues. Attendez le retour du réseau pour les garder.",
            "Se déconnecter", close, model::signOut,
        )
        "delete" -> Confirm(
            "Supprimer votre compte ?",
            "C'est définitif. Vos articles et vos achats restent dans les listes du foyer, sous la mention « Ancien membre ».",
            "Supprimer", close, model::deleteAccount,
        )
        "legal" -> Confirm(
            "Licences", context.assets.open("licenses.txt").bufferedReader().use { it.readText() }, "Fermer", close,
        ) {}
    }
}
