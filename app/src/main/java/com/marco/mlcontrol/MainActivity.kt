package com.marco.mlcontrol

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLNavRow
import com.marco.mltheme.MLSettingsScaffold
import com.marco.mltheme.MLSwitchRow
import com.marco.mltheme.MLTheme
import com.marco.mltheme.MLThemeSettings
import com.marco.mltheme.MLThemeSettingsGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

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
            MLTheme { App() }
        }
    }
}

@Composable
private fun App() {
    val ctx = LocalContext.current
    var mode by remember { mutableStateOf(prefs(ctx).getString("mode", null)) }
    fun choose(value: String?) {
        ctx.stopService(Intent(ctx, ServerService::class.java))
        ctx.stopService(Intent(ctx, ClientService::class.java))
        prefs(ctx).edit().putString("mode", value).apply()
        mode = value
    }
    when (mode) {
        "server" -> ServerScreen { choose(null) }
        "client" -> ClientScreen { choose(null) }
        else -> MLSettingsScaffold("MLControl", onBack = null) {
            MLGroup("Cos'è questo dispositivo?") {
                MLNavRow("Questo telefono", "Il telefono da controllare") { choose("server") }
                MLNavRow("Controlla", "Guarda un altro telefono da qui") { choose("client") }
            }
            MLThemeSettingsGroup()
        }
    }
}

@SuppressLint("BatteryLife")
@Composable
private fun ServerScreen(onChange: () -> Unit) {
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

    // se il server è partito da solo, aprendo l'app riprende anche la posizione
    LaunchedEffect(running) { if (running) start() }
    val askAlways = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }

    var files by remember { mutableStateOf(prefs(ctx).getBoolean("files", false)) }
    var camera by remember { mutableStateOf(prefs(ctx).getBoolean("camera", false)) }
    val cameraAccess = remember(tick) { hasCamera(ctx) }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        tick++
        if (ServerService.running.value) start()
    }
    val fileAccess = remember(tick) { hasFileAccess(ctx) }
    fun askFiles() {
        if (Build.VERSION.SDK_INT >= 30) ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName))
        ) else ask.launch(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE))
    }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var overview by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(tab) {
        while (tab == 0) {
            runCatching { withContext(Dispatchers.Default) { snapshot(ctx) } }.onSuccess { overview = it }
            delay(5000)
        }
    }

    Tabs("Impostazioni", tab, { tab = it }) {
    MLSettingsScaffold(if (tab == 0) "Panoramica" else "Questo telefono", onBack = null) {
        if (tab == 0) overview?.let { Overview(it) } else {
        MLGroup("Accesso") {
            MLSwitchRow("Server attivo", if (running) "Raggiungibile" else "Spento", running) { if (it) start() else stop() }
            MLSwitchRow("Avvio automatico", "Riparte da solo dopo l'accensione del telefono", autostart) {
                autostart = it
                prefs(ctx).edit().putBoolean("autostart", it).apply()
            }
            if (running) {
                Column(Modifier.fillMaxWidth().padding(20.dp)) {
                    Text("Apri nel browser")
                    if (ips.isEmpty()) Text("Nessuna rete")
                    ips.forEach { Text("http://$it:$PORT", fontWeight = FontWeight.Bold) }
                    Spacer(Modifier.height(12.dp))
                    Text("Chiave di accesso")
                    Text(key, style = MaterialTheme.typography.headlineMedium)
                }
                MLNavRow("Cambia la chiave", "Chi usa la vecchia non entra più") { key = newKey(ctx) }
            }
            if (ServerService.ringing.value) {
                MLNavRow("Ferma la suoneria") {
                    ctx.startService(Intent(ctx, ServerService::class.java).setAction(ServerService.STOP_RING))
                }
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
        MLGroup("Permessi") {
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
        MLGroup { MLNavRow("Cambia modalità") { onChange() } }
        }
    }
    }
}

/** Barra in basso con la panoramica e la seconda pagina. */
@Composable
private fun Tabs(second: String, tab: Int, onTab: (Int) -> Unit, camera: Boolean = false, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        androidx.compose.foundation.layout.Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars)) {
            key(tab) { content() }
        }
        NavigationBar {
            NavigationBarItem(tab == 0, { onTab(0) }, { Icon(Icons.Outlined.Dashboard, null) }, label = { Text("Panoramica") })
            NavigationBarItem(tab == 1, { onTab(1) }, { Icon(Icons.Outlined.Tune, null) }, label = { Text(second) })
            if (camera) NavigationBarItem(tab == 2, { onTab(2) }, { Icon(Icons.Outlined.PhotoCamera, null) }, label = { Text("Camera") })
        }
    }
}

@Composable
private fun ClientScreen(onChange: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf(prefs(ctx).getString("host", "").orEmpty()) }
    var key by remember { mutableStateOf(prefs(ctx).getString("remoteKey", "").orEmpty()) }
    var connected by remember { mutableStateOf(host.isNotEmpty()) }
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var status by remember { mutableStateOf("") }

    LaunchedEffect(connected) {
        while (connected) {
            runCatching { withContext(Dispatchers.IO) { JSONObject(call(ctx, "/api/info")) } }
                .onSuccess { data = it; status = "" }
                .onFailure { status = if (it is BadKey) "Chiave errata" else "Telefono non raggiungibile" }
            delay(10000)
        }
    }
    fun send(path: String) = scope.launch {
        runCatching { withContext(Dispatchers.IO) { call(ctx, path, post = true) } }
            .onFailure { status = "Comando non riuscito" }
    }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    var tab by rememberSaveable { mutableIntStateOf(0) }

    Tabs("Comandi e dettagli", tab, { tab = it }, camera = true) {
    MLSettingsScaffold(if (!connected) "Controlla" else if (tab == 0) "Panoramica" else if (tab == 2) "Camera" else "Controlla", onBack = null) {
        if (!connected) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth(), label = { Text("Indirizzo IP del telefono") }, singleLine = true)
                OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text("Chiave di accesso") }, singleLine = true)
                Button(
                    onClick = {
                        host = host.trim().removePrefix("http://").substringBefore("/").substringBefore(":")
                        prefs(ctx).edit().putString("host", host).putString("remoteKey", key.trim().lowercase())
                            .remove("seen").apply()
                        connected = host.isNotEmpty()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Collega") }
            }
        } else {
            if (status.isNotEmpty()) Text(status, Modifier.padding(20.dp), color = MaterialTheme.colorScheme.error)
            if (tab == 0) data?.let { Overview(it) } else if (tab == 2) CameraView() else {
            MLGroup("Comandi") {
                MLNavRow("File e pannello completo", "Si apre nel browser: trasferisci e gestisci i file") {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://$host:$PORT")))
                }
                MLNavRow("Fai suonare") { send("/api/ring") }
                MLNavRow("Ferma la suoneria") { send("/api/stop") }
                data?.optString("map")?.takeIf { it.isNotEmpty() }?.let { url ->
                    MLNavRow("Apri la mappa") { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                }
                MLSwitchRow("Ricevi gli avvisi", "Notifiche da questo telefono", ClientService.running.value) { on ->
                    val service = Intent(ctx, ClientService::class.java)
                    if (on) {
                        if (Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                        ctx.startForegroundService(service)
                    } else ctx.stopService(service)
                }
            }
            data?.let { d ->
                val alerts = d.getJSONArray("alerts")
                if (alerts.length() > 0) MLGroup("Avvisi") {
                    for (i in alerts.length() - 1 downTo maxOf(0, alerts.length() - 5)) {
                        Text(alerts.getJSONObject(i).getString("text"), Modifier.fillMaxWidth().padding(20.dp))
                    }
                }
                val sections = d.getJSONArray("sections")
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
            MLGroup {
                MLNavRow("Cambia indirizzo o chiave") {
                    ctx.stopService(Intent(ctx, ClientService::class.java))
                    connected = false
                    data = null
                    status = ""
                }
            }
            MLGroup { MLNavRow("Cambia modalità") { onChange() } }
            }
        }
        if (!connected) MLGroup { MLNavRow("Cambia modalità") { onChange() } }
    }
    }
}
