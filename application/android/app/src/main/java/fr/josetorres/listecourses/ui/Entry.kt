package fr.josetorres.listecourses.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.josetorres.listecourses.CODE_LENGTH
import fr.josetorres.listecourses.MAX_NAME
import fr.josetorres.listecourses.MainViewModel
import fr.josetorres.listecourses.R
import org.json.JSONObject

@Composable
private fun Centered(content: @Composable () -> Unit) = Column(
    Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
    Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) { content() }

@Composable
fun SignInScreen(model: MainViewModel, ended: Boolean) {
    val language = stringResource(R.string.language_code)
    val browser = rememberLauncherForActivityResult(StartActivityForResult()) { it.data?.let(model::signedIn) }
    Centered {
        Image(
            painterResource(R.drawable.ic_launcher_foreground), null,
            Modifier.size(112.dp).background(colorResource(R.color.icon_background), RoundedCornerShape(28.dp)),
        )
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
        Text(
            stringResource(if (ended) R.string.session_ended else R.string.tagline),
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        ErrorText(model.error)
        Button({ model.signIn(language, browser::launch) }, Modifier.fillMaxWidth().heightIn(52.dp), !model.busy) { Text(stringResource(R.string.sign_in)) }
    }
}

/** Créer un foyer ou en rejoindre un (FOY-1). */
@Composable
fun JoinScreen(model: MainViewModel) {
    var code by rememberSaveable { mutableStateOf("") }
    var naming by rememberSaveable { mutableStateOf(false) }
    fun join() = model.online("POST", "/household/join", JSONObject().put("code", code))
    Centered {
        val me = model.me
        Text(if (me == null) stringResource(R.string.welcome) else stringResource(R.string.welcome_name, me.name), style = MaterialTheme.typography.headlineMedium)
        if (me == null) {
            // Première ouverture : le serveur n'a pas encore répondu
            Text(stringResource(if (model.offline) R.string.error_offline else R.string.loading))
            if (model.offline) Button(model::refresh, enabled = !model.busy) { Text(stringResource(R.string.retry)) }
        } else {
            Text(stringResource(R.string.enter_code), textAlign = TextAlign.Center)
            OutlinedTextField(
                code, { text -> code = text.filter { it in '0'..'9' }.take(CODE_LENGTH) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.invitation_code)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (code.length == CODE_LENGTH) join() }),
            )
            ErrorText(model.error)
            Button(::join, Modifier.fillMaxWidth().heightIn(52.dp), code.length == CODE_LENGTH && !model.busy) { Text(stringResource(R.string.join_household)) }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text(stringResource(R.string.first_person), textAlign = TextAlign.Center)
            OutlinedButton({ naming = true }, Modifier.fillMaxWidth().heightIn(52.dp), !model.busy) { Text(stringResource(R.string.create_household)) }
        }
        TextButton(model::signOut, enabled = !model.busy) { Text(stringResource(R.string.sign_out)) }
    }
    if (naming) AskName(stringResource(R.string.create_household), stringResource(R.string.create), MAX_NAME, close = { naming = false }) {
        model.online("POST", "/household", JSONObject().put("name", it))
    }
}
