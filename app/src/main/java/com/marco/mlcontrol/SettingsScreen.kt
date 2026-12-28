package com.marco.mlcontrol

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLNavRow
import com.marco.mltheme.MLSettingsScaffold
import com.marco.mltheme.MLSwitchRow
import com.marco.mltheme.MLThemeSettingsGroup

@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    var auto by remember { mutableStateOf(prefs(ctx).getBoolean("autoUpdate", true)) }
    MLSettingsScaffold("Impostazioni", onBack = null) {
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
