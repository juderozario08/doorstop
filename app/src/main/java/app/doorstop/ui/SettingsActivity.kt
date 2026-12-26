package app.doorstop.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.doorstop.repository

class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DoorstopTheme {
                Surface(color = MaterialTheme.colorScheme.background) { Screens() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (repository.loaded) repository.applyDueChanges()
    }
}

private const val MAIN = "main"
private const val PICK = "pick"
private const val HOME = "home"
private const val HISTORY = "history"
private const val ADD = "add:"
private const val EDIT = "edit:"

@Composable
private fun Screens() {
    val repository = LocalContext.current.repository
    val ready by produceState(repository.loaded) {
        repository.load()
        value = true
    }
    if (!ready) return
    val state by repository.state.collectAsStateWithLifecycle()
    var screen by rememberSaveable { mutableStateOf(MAIN) }
    val back = { screen = if (screen.startsWith(ADD)) PICK else MAIN }
    BackHandler(screen != MAIN) { back() }

    when {
        screen == PICK -> PickerScreen(state, back) { screen = ADD + it }
        screen == HOME -> HomeLocationScreen(state, back)
        screen == HISTORY -> HistoryScreen(back)
        screen.startsWith(ADD) -> AddScreen(state, screen.removePrefix(ADD), back) { screen = MAIN }
        screen.startsWith(EDIT) && screen.removePrefix(EDIT) in state.apps ->
            EditScreen(state, state.apps.getValue(screen.removePrefix(EDIT)), back)
        else -> MainScreen(
            state,
            onAdd = { screen = PICK },
            onEdit = { screen = EDIT + it },
            onHome = { screen = HOME },
            onHistory = { screen = HISTORY },
        )
    }
}
