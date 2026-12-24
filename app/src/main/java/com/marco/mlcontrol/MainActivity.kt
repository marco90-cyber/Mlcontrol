package com.marco.mlcontrol

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.marco.mltheme.MLSettingsScaffold
import com.marco.mltheme.MLTheme
import com.marco.mltheme.MLThemeSettings

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val theme = MLThemeSettings.get(LocalContext.current).theme
            val dark = if (theme == "auto") isSystemInDarkTheme() else theme == "dark"
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            MLTheme {
                App()
                AppUpdateHost()
            }
        }
    }
}

/** Una volta per avvio: se c'è una versione nuova apre la finestra di aggiornamento. */
private var updateChecked = false

@Composable
private fun AutoUpdate() {
    val ctx = LocalContext.current
    DisposableEffect(Unit) {
        var waiting = false
        val listener = AppUpdate.Listener {
            if (waiting && AppUpdate.state !is AppUpdate.State.Checking) {
                waiting = false
                if (AppUpdate.state is AppUpdate.State.Available) AppUpdate.show()
            }
        }
        AppUpdate.addListener(listener)
        if (!updateChecked && prefs(ctx).getBoolean("autoUpdate", true)) {
            updateChecked = true
            waiting = true
            AppUpdate.check(ctx)
        }
        onDispose { AppUpdate.removeListener(listener) }
    }
}

@Composable
private fun App() {
    val ctx = LocalContext.current
    var mode by remember { mutableStateOf(prefs(ctx).getString("mode", null)) }
    fun choose(value: String) {
        if (value == mode) return
        ctx.stopService(Intent(ctx, ServerService::class.java))
        ctx.stopService(Intent(ctx, ClientService::class.java))
        prefs(ctx).edit().putString("mode", value).apply()
        mode = value
    }
    AutoUpdate()
    when (mode) {
        "server" -> ServerHome(::choose)
        "client" -> ClientHome(::choose)
        else -> Welcome(::choose)
    }
}

@Composable
private fun Welcome(choose: (String) -> Unit) {
    var settings by rememberSaveable { mutableStateOf(false) }
    if (settings) {
        BackHandler { settings = false }
        SettingsScreen(null, choose) { settings = false }
        return
    }
    MLSettingsScaffold("MLControl", onBack = null, actions = {
        IconButton(onClick = { settings = true }) { Icon(Icons.Outlined.Settings, "Impostazioni") }
    }) {
        Text(
            "Come vuoi usare questo dispositivo?",
            Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            style = MaterialTheme.typography.titleMedium
        )
        ChoiceCard("Server", "È il telefono da controllare: mostra le sue informazioni a te", Icons.Outlined.PhoneAndroid, false) {
            choose("server")
        }
        ChoiceCard("Client", "Da qui controlli un altro telefono", Icons.Outlined.Devices, false) { choose("client") }
        Text(
            "Puoi cambiare scelta quando vuoi dalle Impostazioni.",
            Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Barra in basso: ogni voce è un nome con la sua icona. */
@Composable
fun Tabs(items: List<Pair<String, ImageVector>>, tab: Int, onTab: (Int) -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars)) {
            key(tab) { content() }
        }
        NavigationBar {
            items.forEachIndexed { i, (label, icon) ->
                NavigationBarItem(tab == i, { onTab(i) }, { Icon(icon, null) }, label = { Text(label, maxLines = 1) })
            }
        }
    }
}
