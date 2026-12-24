package com.marco.mlcontrol

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLSettingsScaffold
import com.marco.mltheme.MLSwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
fun ClientHome(choose: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var current by remember { Servers.all(ctx); mutableStateOf(Servers.current(ctx)) }
    val connected = current != null
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var status by remember { mutableStateOf("") }
    var tab by rememberSaveable { mutableIntStateOf(if (connected) 0 else 1) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    LaunchedEffect(current) {
        data = null
        status = ""
        while (current != null) {
            runCatching { withContext(Dispatchers.IO) { JSONObject(call(ctx, "/api/info")) } }
                .onSuccess { data = it; status = "" }
                .onFailure { status = if (it is BadKey) "Chiave errata" else "Telefono non raggiungibile" }
            delay(5000)
        }
    }
    fun send(path: String) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { call(ctx, path, post = true) } }
                .onFailure { status = "Comando non riuscito" }
        }
    }
    fun open(url: String) = ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    fun select(server: Server?) {
        if (server?.id != current?.id) ctx.stopService(Intent(ctx, ClientService::class.java))
        Servers.select(ctx, server)
        current = server
    }

    @Composable
    fun Problem() {
        if (status.isNotEmpty()) Text(status, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error)
    }

    @Composable
    fun NotConnected() {
        HeroCard {
            Text("Nessun telefono collegato", style = MaterialTheme.typography.titleLarge)
            Text("Scegli o aggiungi un telefono nella scheda Controllo.")
            Button(onClick = { tab = 1 }) { Text("Collega") }
        }
    }

    Tabs(listOf(
        "Panoramica" to Icons.Outlined.Dashboard, "Controllo" to Icons.Outlined.SettingsRemote,
        "Camera" to Icons.Outlined.PhotoCamera, "Impostazioni" to Icons.Outlined.Settings
    ), tab, { tab = it }) {
        when (tab) {
            0 -> MLSettingsScaffold("Panoramica", onBack = null) {
                if (!connected) NotConnected() else { Problem(); data?.let { Overview(it) } }
            }
            2 -> MLSettingsScaffold("Camera", onBack = null) { if (!connected) NotConnected() else CameraView() }
            3 -> SettingsScreen("client", choose, null)
            else -> MLSettingsScaffold("Controllo", onBack = null) {
                ServerList(current?.id ?: 0) { select(it) }
                if (connected) key(current) {
                    Problem()
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            ActionTile("Fai suonare", Icons.Outlined.NotificationsActive, Modifier.weight(1f)) { send("/api/ring") }
                            ActionTile("Ferma", Icons.Outlined.NotificationsOff, Modifier.weight(1f)) { send("/api/stop") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            ActionTile("File e pannello", Icons.Outlined.Folder, Modifier.weight(1f)) { open("http://${prefs(ctx).getString("host", "")}:$PORT") }
                            val map = data?.optString("map").orEmpty()
                            ActionTile("Mappa", Icons.Outlined.Map, Modifier.weight(1f)) {
                                if (map.isNotEmpty()) open(map) else status = "Posizione non ancora disponibile"
                            }
                        }
                    }
                    RemoteControls()
                    MLGroup("Avvisi") {
                        MLSwitchRow("Ricevi gli avvisi", "Notifiche dal telefono controllato", ClientService.running.value) { on ->
                            val service = Intent(ctx, ClientService::class.java)
                            if (on) {
                                if (Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                                ctx.startForegroundService(service)
                            } else ctx.stopService(service)
                        }
                        data?.optJSONArray("alerts")?.let { alerts ->
                            for (i in alerts.length() - 1 downTo maxOf(0, alerts.length() - 5)) {
                                Text(alerts.getJSONObject(i).getString("text"), Modifier.fillMaxWidth().padding(20.dp))
                            }
                        }
                    }
                    data?.optJSONArray("sections")?.let { sections ->
                        for (i in 0 until sections.length()) {
                            val s = sections.getJSONObject(i)
                            val rows = s.getJSONArray("rows")
                            MLGroup(s.getString("title")) {
                                for (j in 0 until rows.length()) {
                                    val row = rows.getJSONArray(j)
                                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                                        Text(row.getString(0), style = MaterialTheme.typography.labelMedium)
                                        Text(row.getString(1))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
