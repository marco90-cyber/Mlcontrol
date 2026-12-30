package com.marco.mlcontrol

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import com.marco.mltheme.MLSettingsScaffold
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

    val changed = Servers.changed.intValue
    LaunchedEffect(changed) { if (changed > 0) current = Servers.current(ctx) }
    LaunchedEffect(current?.id, current?.key) {
        data = null
        status = ""
        val id = current?.id ?: 0
        // si ferma quando l'app non è in primo piano
        if (current != null) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                runCatching { withContext(Dispatchers.IO) { JSONObject(call(ctx, "/api/info")).also { Servers.learn(ctx, id, it) } } }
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
        val other = server?.id != current?.id
        if (other) ctx.stopService(Intent(ctx, ClientService::class.java))
        Servers.select(ctx, server)
        // gli avvisi seguono il telefono scelto
        if (other && server != null && ClientService.wanted(ctx)) ClientService.turn(ctx, true)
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
    // arrivo da una notifica
    val asked = askedPage.value
    LaunchedEffect(asked) {
        if (asked.isNotEmpty()) {
            page = asked
            tab = 1
            askedPage.value = ""
        }
    }
    val api: Api = { path, post -> call(ctx, path, post) }
    BackHandler(tab == 1 && page.isNotEmpty()) { page = "" }

    val mic = Category("mic", "Microfono", "Ascolta dal vivo", Icons.Outlined.Mic)
    val updates = Category(
        "update", "Aggiornamenti", "Telefono controllato e questa app", Icons.Outlined.SystemUpdate,
        AppUpdate.installedName(ctx)
    )
    val categories = listOf(
        Category("alerts", "Avvisi", "Blackout, cronologia, notifiche e prove", Icons.Outlined.NotificationsActive),
        Category("rules", "Automazioni", "Se succede questo, fai quello", Icons.Outlined.AutoAwesome),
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
            tab == 2 -> SettingsScreen(current?.name) { page = "phones"; tab = 1 }
            connected && page == "files" -> RemoteFiles { page = "" }
            connected && page == "apps" -> AppsPage({ page = "" }) { page = "screen" }
            connected && page.isNotEmpty() -> key(current?.id, page) {
                val title = categories.firstOrNull { it.id == page }?.name ?: "I miei telefoni"
                MLSettingsScaffold(title, onBack = { page = "" }) {
                    Problem()
                    when (page) {
                        "phones" -> ServerList(current?.id ?: 0) { select(it); page = "" }
                        "alerts" -> AlertsPage(api, current?.tail.orEmpty())
                        "rules" -> RulesPage(api)
                        "net" -> NetworkPage(api, data)
                        "server" -> CenterPage(api)
                        "camera" -> CameraView()
                        "cmd" -> CommandsPage(api)
                        "sensors" -> SensorsPage(api)
                        "mic" -> MicPage()
                        "guard" -> GuardPage(api)
                        "screen" -> ScreenPage()
                        "update" -> UpdatePage(api)
                        else -> DetailsPage(data, ::open)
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
