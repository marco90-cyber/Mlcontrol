package com.marco.mlcontrol

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLSettingsScaffold
import com.marco.mltheme.MLSwitchRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
fun ClientHome() {
    val ctx = LocalContext.current
    var current by remember { Servers.all(ctx); mutableStateOf(Servers.current(ctx)) }
    val connected = current != null
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var status by remember { mutableStateOf("") }
    var tab by rememberSaveable { mutableIntStateOf(if (connected) 0 else 1) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    LaunchedEffect(current) {
        data = null
        status = ""
        // si ferma quando l'app non è in primo piano
        if (current != null) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching { withContext(Dispatchers.IO) { JSONObject(call(ctx, "/api/info")) } }
                    .onSuccess { data = it; status = "" }
                    .onFailure {
                        if (it is CancellationException) throw it
                        status = if (it is BadKey) "Chiave errata" else "Telefono non raggiungibile"
                    }
                delay(5000)
            }
        }
    }
    fun ring() {
        scope.launch {
            val ok = runCatching { withContext(Dispatchers.IO) { call(ctx, "/api/ring", post = true) } }.isSuccess
            Toast.makeText(ctx, if (ok) "Il telefono suona per 30 secondi" else "Comando non riuscito", Toast.LENGTH_SHORT).show()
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
            Text("Scegli o aggiungi un telefono nella scheda Categorie.")
            Button(onClick = { tab = 1 }) { Text("Collega") }
        }
    }

    var page by rememberSaveable { mutableStateOf("") }
    val api: Api = { path, post -> call(ctx, path, post) }
    BackHandler(tab == 1 && page.isNotEmpty()) { page = "" }

    @Composable
    fun Details() {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            val map = data?.optString("map").orEmpty()
            ActionTile("Mappa", Icons.Outlined.Map, Modifier.fillMaxWidth()) {
                if (map.isNotEmpty()) open(map) else status = "Posizione non ancora disponibile"
            }
        }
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
        data?.optJSONArray("sections")?.let { InfoGroups(it) }
    }

    val mic = Category("mic", "Microfono", "Ascolta dal vivo", Icons.Outlined.Mic)
    val updates = Category(
        "update", "Aggiornamenti", "Telefono controllato e questa app", Icons.Outlined.SystemUpdate,
        AppUpdate.installedName(ctx)
    )
    val categories = listOf(
        Category("net", "Network Center", "4G/5G, IP, ping, velocità, disconnessioni", Icons.Outlined.NetworkCheck),
        Category("files", "File Manager", "Cartelle, anteprime, spazio, download e upload", Icons.Outlined.Folder),
        Category("server", "Server Center", "Stato, riavvio, registri, diagnostica, avvisi", Icons.Outlined.Dns),
        Category("camera", "Camera", "Guarda dalle fotocamere", Icons.Outlined.PhotoCamera),
        mic, updates,
        Category("guard", "Sorveglianza", "Movimento e rumori, con avvisi", Icons.Outlined.Shield),
        Category("screen", "Schermo", "Guarda e tocca il telefono", Icons.Outlined.Smartphone),
        Category("apps", "App", "Aprire, installare, disinstallare, cache", Icons.Outlined.Android),
        Category("cmd", "Comandi", "Suoni, musica, luminosità, link, programmati", Icons.Outlined.SettingsRemote),
        Category("sensors", "Sensori", "Luce, bussola, movimento, pressione, passi", Icons.Outlined.Sensors),
        Category("info", "Dettagli e posizione", "Telefono, app, mappa e avvisi", Icons.Outlined.LocationOn)
    )

    Tabs(listOf(
        "Panoramica" to Icons.Outlined.Dashboard, "Categorie" to Icons.Outlined.Apps,
        "Impostazioni" to Icons.Outlined.Settings
    ), tab, { tab = it; page = "" }) {
        when {
            tab == 0 -> MLSettingsScaffold("Panoramica", onBack = null) {
                if (!connected) NotConnected() else {
                    Overview(current?.name.orEmpty(), data, status, ::ring) { page = it; tab = 1 }
                }
            }
            tab == 2 -> SettingsScreen()
            connected && page == "files" -> RemoteFiles { page = "" }
            connected && page.isNotEmpty() -> key(current, page) {
                val title = categories.firstOrNull { it.id == page }?.name ?: "I miei telefoni"
                MLSettingsScaffold(title, onBack = { page = "" }) {
                    Problem()
                    when (page) {
                        "phones" -> ServerList(current?.id ?: 0) { select(it); page = "" }
                        "net" -> { SignalCard(data); NetworkPage(api) }
                        "server" -> CenterPage(api)
                        "camera" -> CameraView()
                        "cmd" -> CommandsPage(api)
                        "sensors" -> SensorsPage(api)
                        "mic" -> MicControl()
                        "guard" -> GuardPage()
                        "screen" -> ScreenPage()
                        "apps" -> AppsPage { page = "screen" }
                        "update" -> UpdateControl()
                        else -> Details()
                    }
                }
            }
            else -> MLSettingsScaffold("Categorie", onBack = null) {
                if (!connected) ServerList(0) { select(it) }
                else CategoryGrid(
                    data, current?.name.orEmpty(), status.ifEmpty { "Collegato · tocca per cambiare telefono" },
                    status.isEmpty(), categories, onStatus = { page = "phones" }
                ) { page = it }
            }
        }
    }
}
