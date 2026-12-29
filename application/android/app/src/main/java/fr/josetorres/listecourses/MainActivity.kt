package fr.josetorres.listecourses

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import fr.josetorres.listecourses.ui.AppTheme
import fr.josetorres.listecourses.ui.HistoryScreen
import fr.josetorres.listecourses.ui.HomeScreen
import fr.josetorres.listecourses.ui.HouseholdScreen
import fr.josetorres.listecourses.ui.JoinScreen
import fr.josetorres.listecourses.ui.ListScreen
import fr.josetorres.listecourses.ui.SettingsScreen
import fr.josetorres.listecourses.ui.SignInScreen
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model by viewModels<MainViewModel>()

    override fun attachBaseContext(base: Context) =
        super.attachBaseContext(base.inLanguage((base.applicationContext as App).language.value))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Pas après une rotation : la personne a pu quitter cette liste depuis
        if (savedInstanceState == null) model.asked = Alerts.listOf(intent)
        // Une autre langue change tous les textes : le plus simple est de redessiner l'écran
        lifecycleScope.launch { (application as App).language.drop(1).collect { recreate() } }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { model.refresh() }
                model.locationAnswered()
                model.alertsAnswered()
                // Le flux en direct ne sert qu'à un membre connecté, écran ouvert
                snapshotFlow { model.session?.ended == false && model.me?.household != null }
                    .distinctUntilChanged().collectLatest { if (it) model.live() }
            }
        }
        setContent { AppTheme { Surface(Modifier.fillMaxSize()) { Screens(model) } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Alerts.listOf(intent)?.let { model.asked = it }
    }
}

@androidx.compose.runtime.Composable
private fun Screens(model: MainViewModel) {
    var screen by rememberSaveable { mutableStateOf("home") }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val session = model.session
    val me = model.me
    val lists = model.lists
    fun back() {
        if (opened != null) opened = null else screen = "home"
        model.error = null
    }
    if (!model.ready) return
    if (session == null || session.ended) {
        screen = "home"
        opened = null
        return SignInScreen(model, session != null)
    }
    if (me?.household == null) return JoinScreen(model)
    if (lists == null) return
    LaunchedEffect(model.asked) {
        opened = model.asked ?: return@LaunchedEffect
        model.asked = null
    }
    BackHandler(opened != null || screen != "home", ::back)
    val list = opened?.let { id -> lists.find { it.id == id } }
    LifecycleStartEffect(list?.id) {
        model.viewing(list?.id)
        onStopOrDispose { model.viewing(null) }
    }
    when {
        list != null -> ListScreen(model, list, ::back)
        screen == "history" -> HistoryScreen(model, ::back) { opened = it }
        screen == "household" -> HouseholdScreen(model, me, ::back)
        screen == "settings" -> SettingsScreen(model, me, ::back)
        else -> HomeScreen(model, me, me.household, { opened = it }) { screen = it }
    }
}
