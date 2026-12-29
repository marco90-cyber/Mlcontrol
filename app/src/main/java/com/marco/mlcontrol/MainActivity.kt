package com.marco.mlcontrol

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import com.marco.mltheme.MLTheme
import com.marco.mltheme.MLThemeSettings

/** Categoria da aprire, chiesta toccando una notifica. */
val askedPage = mutableStateOf("")

class MainActivity : ComponentActivity() {
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("page")?.let { askedPage.value = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) intent.getStringExtra("page")?.let { askedPage.value = it }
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
    // chi usava questo telefono come server viene avvisato: quella parte ora è in MlServer
    var wasServer by remember { mutableStateOf(prefs(ctx).getString("mode", null) == "server") }
    AutoUpdate()
    ClientHome()
    if (wasServer) {
        fun close() {
            prefs(ctx).edit().remove("mode").apply()
            wasServer = false
        }
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Il server ora è in MlServer") },
            text = { Text("MLControl adesso serve solo per controllare. Per rendere controllabile questo telefono installa MlServer.") },
            confirmButton = {
                Button(onClick = {
                    AppUpdate.openPage(ctx, "https://github.com/marco90-cyber/MlServer/releases/latest")
                }) { Text("Scarica MlServer") }
            },
            dismissButton = { TextButton(onClick = { close() }) { Text("Ho capito") } }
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
