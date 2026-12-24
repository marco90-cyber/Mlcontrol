package com.marco.mlcontrol

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLNavRow
import com.marco.mltheme.MLSettingsScaffold
import com.marco.mltheme.MLSwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLDecoder

@Composable
fun ServerHome(choose: (String) -> Unit) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var overview by remember { mutableStateOf<JSONObject?>(null) }
    val page = rememberSaveable { mutableStateOf("") }
    val shortcuts = serverShortcuts(ctx)
    fun open(id: String) {
        if (id == "update") AppUpdate.open(ctx)
        else {
            page.value = "functions"
            tab = 1
        }
    }
    LaunchedEffect(tab) {
        while (tab != 2) {
            runCatching { withContext(Dispatchers.Default) { snapshot(ctx) } }.onSuccess { overview = it }
            delay(5000)
        }
    }
    // se il server è partito da solo, aprendo l'app riprende posizione e fotocamera
    val running = ServerService.running.value
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(running) {
        if (running) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            ctx.startForegroundService(Intent(ctx, ServerService::class.java))
        }
    }

    Tabs(listOf("Panoramica" to Icons.Outlined.Dashboard, "Server" to Icons.Outlined.Dns, "Impostazioni" to Icons.Outlined.Settings), tab, { tab = it }) {
        when (tab) {
            0 -> MLSettingsScaffold("Panoramica", onBack = null) {
                CategoryGrid(overview, null, "", true, shortcuts, onStatus = null) { open(it) }
                overview?.let { Overview(it) }
            }
            1 -> ServerScreen(overview, page)
            else -> SettingsScreen("server", choose, null)
        }
    }
}

private fun serverShortcuts(ctx: Context) = listOf(
    Category("mic", "Microfono", "Ascolto da remoto", Icons.Outlined.Mic),
    Category("update", "Aggiornamenti", "Cerca una nuova versione", Icons.Outlined.SystemUpdate, AppUpdate.installedName(ctx))
)

@SuppressLint("BatteryLife")
@Composable
private fun ServerScreen(overview: JSONObject?, pageState: MutableState<String>) {
    val ctx = LocalContext.current
    var key by remember { mutableStateOf(accessKey(ctx)) }
    // permessi e indirizzi vengono riletti ogni due secondi, anche tornando dalle impostazioni
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2000); tick++ } }
    val ips = remember(tick) { addresses() }
    val location = remember(tick) { hasLocation(ctx) }
    val usage = remember(tick) { hasUsageAccess(ctx) }
    val unrestricted = remember(tick) {
        ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    }
    val running = ServerService.running.value
    val background = remember(tick) { hasBackgroundLocation(ctx) }
    var autostart by remember { mutableStateOf(prefs(ctx).getBoolean("autostart", false)) }

    fun start() = ctx.startForegroundService(Intent(ctx, ServerService::class.java))
    fun stop() = ctx.stopService(Intent(ctx, ServerService::class.java))

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    fun permissions() {
        val list = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
        ask.launch(list.toTypedArray())
    }

    val askAlways = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }

    var files by remember { mutableStateOf(prefs(ctx).getBoolean("files", false)) }
    var camera by remember { mutableStateOf(prefs(ctx).getBoolean("camera", false)) }
    val cameraAccess = remember(tick) { hasCamera(ctx) }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        tick++
        if (ServerService.running.value) start()
    }
    var mic by remember { mutableStateOf(prefs(ctx).getBoolean("mic", false)) }
    val micAccess = remember(tick) { hasMic(ctx) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        tick++
        if (ServerService.running.value) start()
    }
    val fileAccess = remember(tick) { hasFileAccess(ctx) }
    fun askFiles() {
        if (Build.VERSION.SDK_INT >= 30) ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName))
        ) else ask.launch(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE))
    }

    var setup by rememberSaveable { mutableStateOf(false) }
    if (setup) SetupDialog {
        setup = false
        files = prefs(ctx).getBoolean("files", false)
        camera = prefs(ctx).getBoolean("camera", false)
        mic = prefs(ctx).getBoolean("mic", false)
        tick++
        start()
    }

    var page by pageState
    BackHandler(page.isNotEmpty()) { page = "" }
    val categories = listOf(
        Category("functions", "Funzioni da remoto", "File, fotocamera e microfono", Icons.Outlined.Tune),
        Category("permissions", "Permessi", "Cosa può fare MLControl", Icons.Outlined.Security),
        Category("server", "Server Center", "Stato, riavvio, registri, diagnostica, avvisi", Icons.Outlined.Dns),
        Category("net", "Network Center", "4G/5G, IP, ping, velocità, disconnessioni", Icons.Outlined.NetworkCheck)
    )
    val api: Api = { path, post ->
        val request = Request(if (post) "POST" else "GET", path.substringBefore('?'),
            path.substringAfter('?', "").split('&').filter { '=' in it }.associate {
                it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }, "".byteInputStream(), 0)
        val response = if (path.startsWith("/api/net")) Net.handle(ctx, request)
        else Center.handle(ctx, request) {
            // riavvio dal telefono stesso: si spegne e si riaccende il servizio
            android.os.Handler(android.os.Looper.getMainLooper()).post { stop(); start() }
        }
        java.io.ByteArrayOutputStream().also { response.write(it) }.toString("UTF-8")
    }

    androidx.compose.runtime.key(page) {
        val title = categories.firstOrNull { it.id == page }?.name ?: "Server"
        MLSettingsScaffold(title, onBack = if (page.isEmpty()) null else ({ page = "" })) {
            when (page) {
                "functions" -> {
                    var apps by remember(tick) { mutableStateOf(prefs(ctx).getBoolean("apps", false)) }
                    var screen by remember(tick) { mutableStateOf(prefs(ctx).getBoolean("screen", false)) }
                    MLGroup("Schermo e app") {
                        MLSwitchRow("Schermo da remoto", "Vedere e toccare lo schermo; una notifica avvisa", screen) {
                            screen = it
                            prefs(ctx).edit().putBoolean("screen", it).apply()
                        }
                        if (screen) MLNavRow("Accessibilità", if (remember(tick) { ScreenService.enabled(ctx) }) "Attiva" else "Da attivare") {
                            ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                        MLSwitchRow("Gestione app", "Aprire, installare e disinstallare da remoto", apps) {
                            apps = it
                            prefs(ctx).edit().putBoolean("apps", it).apply()
                        }
                    }
                MLGroup("File") {
                    MLSwitchRow("Accesso ai file", "Sfoglia, carica, scarica ed elimina da remoto", files) {
                        files = it
                        prefs(ctx).edit().putBoolean("files", it).apply()
                        if (it && !fileAccess) askFiles()
                    }
                    if (files && !fileAccess) MLNavRow("Permesso per i file", "Da concedere") { askFiles() }
                }
                MLGroup("Fotocamera") {
                    MLSwitchRow("Fotocamera da remoto", "Guarda dalle fotocamere; una notifica avvisa mentre è in uso", camera) {
                        camera = it
                        prefs(ctx).edit().putBoolean("camera", it).apply()
                        if (it && !cameraAccess) askCamera.launch(Manifest.permission.CAMERA)
                        else if (running) start()
                    }
                    if (camera && !cameraAccess) MLNavRow("Permesso fotocamera", "Da concedere") { askCamera.launch(Manifest.permission.CAMERA) }
                }
                MLGroup("Microfono") {
                    MLSwitchRow("Microfono da remoto", "Ascolto dal vivo; una notifica avvisa mentre è in uso", mic) {
                        mic = it
                        prefs(ctx).edit().putBoolean("mic", it).apply()
                        if (it && !micAccess) askMic.launch(Manifest.permission.RECORD_AUDIO)
                        else if (running) start()
                    }
                    if (mic && !micAccess) MLNavRow("Permesso microfono", "Da concedere") { askMic.launch(Manifest.permission.RECORD_AUDIO) }
                }
                }
                "permissions" -> {
                MLGroup("Permessi") {
                    MLNavRow("Concedi tutti i permessi", "Le richieste arrivano una dopo l'altra") { setup = true }
                    MLNavRow("Aggiornamento da remoto", if (remember(tick) { AppUpdate.canInstall(ctx) }) "Permesso concesso" else "Da concedere") {
                        AppUpdate.openInstallPermission(ctx)
                    }
                    MLNavRow("Posizione e notifiche", if (location) "Posizione concessa" else "Da concedere") { permissions() }
                    if (Build.VERSION.SDK_INT >= 29 && location) {
                        MLNavRow("Posizione sempre", if (background) "Concessa" else "Scegli \"Consenti sempre\": serve con l'avvio automatico") {
                            askAlways.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                        }
                    }
                    MLNavRow("Utilizzo delle app", if (usage) "Concesso" else "Da concedere") {
                        ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    }
                    MLNavRow("Batteria senza limiti", if (unrestricted) "Attivo" else "Consigliato: evita che il server si fermi") {
                        ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)))
                    }
                }
                    if (running) Text("Dopo aver cambiato i permessi, spegni e riaccendi il server.", Modifier.padding(20.dp))
                }
                "server" -> CenterPage(api)
                "net" -> NetworkPage(api)
                else -> {
                HeroCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (running) "Server attivo" else "Server spento", style = MaterialTheme.typography.headlineSmall)
                            Text(if (running) "Raggiungibile dal browser o dal client" else "Accendilo per collegarti")
                        }
                        Switch(running, { if (!it) stop() else if (!prefs(ctx).getBoolean("setupDone", false)) setup = true else start() })
                    }
                    if (running) {
                        HorizontalDivider()
                        Text("Indirizzo", style = MaterialTheme.typography.labelMedium)
                        if (ips.isEmpty()) Text("Nessuna rete")
                        SelectionContainer {
                            Column { ips.forEach { Text("http://$it:$PORT", style = MaterialTheme.typography.titleMedium) } }
                        }
                        Text("Chiave di accesso", style = MaterialTheme.typography.labelMedium)
                        SelectionContainer { Text(key, style = MaterialTheme.typography.headlineMedium) }
                    }
                }
                MLGroup("Accesso") {
                    MLSwitchRow("Avvio automatico", "Riparte da solo dopo l'accensione del telefono", autostart) {
                        autostart = it
                        prefs(ctx).edit().putBoolean("autostart", it).apply()
                    }
                    if (running) {
                        MLNavRow("Cambia la chiave", "Chi usa la vecchia non entra più") { key = newKey(ctx) }
                    }
                    if (ServerService.ringing.value) {
                        MLNavRow("Ferma la suoneria") {
                            ctx.startService(Intent(ctx, ServerService::class.java).setAction(ServerService.STOP_RING))
                        }
                    }
                }
                    CategoryGrid(
                        overview, if (running) "Server attivo" else "Server spento",
                        overview?.optJSONObject("status")?.optString("note").orEmpty(), running, categories + serverShortcuts(ctx), onStatus = null
                    ) {
                        when (it) {
                            "update" -> AppUpdate.open(ctx)
                            "mic" -> page = "functions"
                            else -> page = it
                        }
                    }
                }
            }
        }
    }
}
