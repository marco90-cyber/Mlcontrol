package com.marco.mlcontrol

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLNavRow
import com.marco.mltheme.MLSettingsScaffold
import com.marco.mltheme.MLSwitchRow
import com.marco.mltheme.MLThemeSettingsGroup

@Composable
fun SettingsScreen(mode: String?, choose: (String) -> Unit, onBack: (() -> Unit)?) {
    val ctx = LocalContext.current
    var auto by remember { mutableStateOf(prefs(ctx).getBoolean("autoUpdate", true)) }
    MLSettingsScaffold("Impostazioni", onBack = onBack) {
        Text("Modalità", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary)
        ChoiceCard("Server", "Il telefono da controllare", Icons.Outlined.PhoneAndroid, mode == "server") { choose("server") }
        ChoiceCard("Client", "Controlla un altro telefono", Icons.Outlined.Devices, mode == "client") { choose("client") }
        MLThemeSettingsGroup()
        MLGroup("Aggiornamenti") {
            MLNavRow("Controlla aggiornamenti", "Versione installata: ${AppUpdate.installedName(ctx)}", icon = Icons.Outlined.SystemUpdate) {
                AppUpdate.open(ctx)
            }
            MLSwitchRow("Controlla all'avvio", "Avvisa quando c'è una versione nuova", auto) {
                auto = it
                prefs(ctx).edit().putBoolean("autoUpdate", it).apply()
            }
        }
        MLGroup("Informazioni") {
            MLNavRow("Codice su GitHub", "marco90-cyber/Mlcontrol · GPL-3.0", icon = Icons.Outlined.Info) {
                AppUpdate.openPage(ctx, "https://github.com/" + AppUpdate.REPO)
            }
        }
    }
}
