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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.josetorres.listecourses.BuildConfig
import fr.josetorres.listecourses.MAX_NAME
import fr.josetorres.listecourses.MainViewModel
import fr.josetorres.listecourses.Me
import fr.josetorres.listecourses.R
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
    val words = LocalResources.current
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    val close = { asking = null }

    fun invite() = model.online("POST", "/household/invitations") {
        val text = words.getString(R.string.invitation_message, it.getString("code"))
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, words.getString(R.string.send_invitation)))
    }

    Form(model, stringResource(R.string.household), back) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(household.name, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            if (me.administrator) TextButton({ asking = "rename" }) { Text(stringResource(R.string.rename)) }
        }
        for (member in household.members) {
            Row(Modifier.heightIn(56.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (member.id == me.id) stringResource(R.string.you, member.name) else member.name, style = MaterialTheme.typography.bodyLarge)
                    if (member.administrator) Text(stringResource(R.string.administrator), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (me.administrator && member.id != me.id) Menu(
                    stringResource(R.string.actions_on, member.name),
                    stringResource(R.string.make_administrator) to { asking = "promote ${member.id}" },
                    stringResource(R.string.remove_member) to { asking = "remove ${member.id}" },
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (me.administrator) Button(::invite, Modifier.fillMaxWidth().heightIn(52.dp), !model.busy) { Text(stringResource(R.string.invite)) }
        else Text(stringResource(R.string.invite_administrator), color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton({ asking = "leave" }, Modifier.fillMaxWidth().heightIn(52.dp), !model.busy) { Text(stringResource(R.string.leave)) }
    }

    val chosen = household.members.find { it.id == asking?.substringAfter(' ') }
    when (asking?.substringBefore(' ')) {
        "rename" -> AskName(stringResource(R.string.rename_household), stringResource(R.string.rename), MAX_NAME, household.name, close) {
            model.online("PATCH", "/household", JSONObject().put("name", it))
        }
        "promote" -> if (chosen != null) Confirm(
            stringResource(R.string.promote_title, chosen.name), stringResource(R.string.promote_text), stringResource(R.string.promote), close,
        ) { model.online("PUT", "/household/administrator", JSONObject().put("member_id", chosen.id)) }
        "remove" -> if (chosen != null) Confirm(
            stringResource(R.string.remove_title, chosen.name), stringResource(R.string.remove_text), stringResource(R.string.remove), close,
        ) { model.online("DELETE", "/household/members/${chosen.id}") }
        "leave" -> Confirm(
            stringResource(R.string.leave_title), stringResource(R.string.leave_text), stringResource(R.string.leave_action), close,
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
    Toggle(stringResource(R.string.location_setting), model.locationWanted, stringResource(R.string.location_setting_hint), change = model::wantLocation)
    if (model.locationWanted && !model.locationAllowed) {
        Text(stringResource(R.string.location_not_allowed), color = muted)
        OutlinedButton({ ask.launch(LOCATION) }, Modifier.fillMaxWidth().heightIn(52.dp)) { Text(stringResource(R.string.location_allow)) }
    }
    Text(
        if (model.storeCount == 0) stringResource(R.string.stores_missing)
        else stringResource(R.string.stores_known, "%,d".format(locale(), model.storeCount)),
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
    Text(stringResource(R.string.alerts_heading), style = MaterialTheme.typography.titleMedium)
    for ((key, title, on) in listOf(
        Triple("lists", R.string.alerts_lists, me.wanted.lists),
        Triple("items", R.string.alerts_items, me.wanted.items),
        Triple("purchases", R.string.alerts_purchases, me.wanted.purchases),
    )) Toggle(stringResource(title), on, enabled = !model.busy) { model.online("PATCH", "/me/notifications", JSONObject().put(key, it)) }
    if (!model.alertsAllowed) {
        Text(stringResource(R.string.alerts_blocked), color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(
            {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            },
            Modifier.fillMaxWidth().heightIn(52.dp),
        ) { Text(stringResource(R.string.alerts_allow)) }
    }
}

/** Avant la demande d'Android (NOT-8), qui n'existe que depuis Android 13. */
@Composable
fun AlertIntroduction(model: MainViewModel) {
    val ask = rememberLauncherForActivityResult(RequestPermission()) { model.alertsAnswered() }
    if (Build.VERSION.SDK_INT < 33 || !model.alertsAvailable || model.alertsAllowed || model.alertsExplained) return
    AlertDialog(
        model::alertsExplained,
        { TextButton({ model.alertsExplained(); ask.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text(stringResource(R.string.go_on)) } },
        dismissButton = { TextButton(model::alertsExplained) { Text(stringResource(R.string.no_thanks)) } },
        title = { Text(stringResource(R.string.alerts_title)) },
        text = {
            Text(stringResource(R.string.alerts_text))
        },
    )
}

/** La langue suit le compte, donc tous les appareils. */
@Composable
private fun LanguageSettings(model: MainViewModel) {
    val current = stringResource(R.string.language_code)
    Text(stringResource(R.string.language), style = MaterialTheme.typography.titleMedium)
    Row(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
        for ((code, name) in listOf("fr" to "Français", "en" to "English")) FilterChip(
            code == current, { model.speak(code) }, { Text(name) }, Modifier.semantics { role = Role.RadioButton }, enabled = !model.busy,
        )
    }
}

@Composable
fun SettingsScreen(model: MainViewModel, me: Me, back: () -> Unit) {
    val context = LocalContext.current
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    val close = { asking = null }
    Form(model, stringResource(R.string.settings), back) {
        Text(me.name, style = MaterialTheme.typography.headlineSmall)
        if (me.administrator) Text(stringResource(R.string.administrator_of, me.household?.name.orEmpty()))
        Text(stringResource(R.string.name_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        LanguageSettings(model)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        LocationSettings(model)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (model.alertsAvailable) {
            AlertSettings(model, me)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        OutlinedButton({ asking = "out" }, Modifier.fillMaxWidth().heightIn(52.dp), !model.busy) { Text(stringResource(R.string.sign_out)) }
        TextButton({ asking = "delete" }, enabled = !model.busy) { Text(stringResource(R.string.delete_account), color = MaterialTheme.colorScheme.error) }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(stringResource(R.string.version, BuildConfig.VERSION_NAME), color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ asking = "legal" }) { Text(stringResource(R.string.licences)) }
    }
    when (asking) {
        "out" -> Confirm(
            stringResource(R.string.sign_out_title),
            if (model.waiting == 0) stringResource(R.string.sign_out_safe)
            else pluralStringResource(R.plurals.sign_out_waiting, model.waiting, model.waiting),
            stringResource(R.string.sign_out), close, model::signOut,
        )
        "delete" -> Confirm(
            stringResource(R.string.delete_account_title),
            stringResource(R.string.delete_account_text),
            stringResource(R.string.delete), close, model::deleteAccount,
        )
        "legal" -> Confirm(
            stringResource(R.string.licences), context.assets.open("licenses.txt").bufferedReader().use { it.readText() }, stringResource(R.string.close), close,
        ) {}
    }
}
