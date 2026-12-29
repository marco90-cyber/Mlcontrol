package com.marco.mlcontrol

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLNavRow
import com.marco.mltheme.MLSettingsScaffold
import com.marco.mltheme.MLSwitchRow
import com.marco.mltheme.MLThemeSettingsGroup

@Composable
fun SettingsScreen(phone: String?, openPhones: () -> Unit) {
    val ctx = LocalContext.current
    var auto by remember { mutableStateOf(prefs(ctx).getBoolean("autoUpdate", true)) }
    MLSettingsScaffold("Impostazioni", onBack = null) {
        HeroCard {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.SettingsRemote, null, Modifier.size(40.dp))
                Column {
                    Text("MLControl", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("Versione ${AppUpdate.installedName(ctx)}")
                }
            }
        }
        MLGroup("Telefono controllato") {
            MLNavRow(phone ?: "Nessun telefono collegato", "Cambia, aggiungi o modifica", icon = Icons.Outlined.Smartphone) { openPhones() }
            if (phone != null) NotifySwitch("Ricevi gli avvisi", "Batteria, rete, sorveglianza e altro")
        }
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
