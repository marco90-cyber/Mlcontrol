package com.marco.mlcontrol

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

private class Item(val id: String, val title: String, val note: String, val granted: (Context) -> Boolean)

private fun items() = listOfNotNull(
    Item("base", "Posizione e notifiche", "Per la mappa e gli avvisi") {
        hasLocation(it) && (Build.VERSION.SDK_INT < 33 || granted(it, Manifest.permission.POST_NOTIFICATIONS))
    },
    if (Build.VERSION.SDK_INT >= 29) Item("always", "Posizione sempre", "Scegli \"Consenti sempre\"") { hasBackgroundLocation(it) } else null,
    Item("camera", "Fotocamera da remoto", "Guardare dalle fotocamere") { hasCamera(it) },
    Item("mic", "Microfono da remoto", "Ascoltare dal vivo") { hasMic(it) },
    Item("files", "Accesso ai file", "Sfogliare e gestire i file") { hasFileAccess(it) },
    Item("usage", "Utilizzo delle app", "Vedere quanto usi le app") { hasUsageAccess(it) },
    Item("battery", "Batteria senza limiti", "Il server non viene fermato") {
        it.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(it.packageName)
    },
    Item("install", "Aggiornamento da remoto", "Permette a MLControl di aggiornarsi") { AppUpdate.canInstall(it) },
    Item("overlay", "Riattivare camera e microfono", "Mostra sopra altre app") { Settings.canDrawOverlays(it) },
    Item("apps", "Gestione app da remoto", "Aprire, installare e disinstallare") { prefs(it).getBoolean("apps", false) },
    if (Build.VERSION.SDK_INT >= 30) Item("screen", "Schermo da remoto", "Accessibilità: attiva MLControl") {
        ScreenService.enabled(it) && prefs(it).getBoolean("screen", false)
    } else null
)

/** Tutte le richieste di permesso in fila: una dopo l'altra, senza cercarle. */
@SuppressLint("BatteryLife")
@Composable
fun SetupDialog(done: () -> Unit) {
    val ctx = LocalContext.current
    val all = remember { items() }
    var chosen by rememberSaveable { mutableStateOf(all.map { it.id }.filter { it != "mic" }.joinToString(",")) }
    var queue by rememberSaveable { mutableStateOf("") }
    var step by rememberSaveable { mutableIntStateOf(-1) }
    fun wants(id: String) = id in chosen.split(",")

    fun finish() {
        val edit = prefs(ctx).edit().putBoolean("setupDone", true)
        listOf("camera", "mic", "files").forEach { id ->
            if (wants(id) && all.first { it.id == id }.granted(ctx)) edit.putBoolean(id, true)
        }
        if (wants("apps")) edit.putBoolean("apps", true)
        if (wants("screen")) edit.putBoolean("screen", true)
        edit.apply()
        done()
    }

    val many = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { step++ }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { step++ }
    val page = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { step++ }
    val mine = Uri.parse("package:" + ctx.packageName)

    LaunchedEffect(step) {
        if (step < 0) return@LaunchedEffect
        val id = queue.split(",").getOrNull(step)
        if (id == null) {
            finish()
            return@LaunchedEffect
        }
        runCatching {
            when (id) {
                "runtime" -> {
                    val list = mutableListOf<String>()
                    if (wants("base")) {
                        list += Manifest.permission.ACCESS_FINE_LOCATION
                        list += Manifest.permission.ACCESS_COARSE_LOCATION
                        if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
                    }
                    if (wants("camera")) list += Manifest.permission.CAMERA
                    if (wants("mic")) list += Manifest.permission.RECORD_AUDIO
                    if (wants("files") && Build.VERSION.SDK_INT < 30) list += Manifest.permission.WRITE_EXTERNAL_STORAGE
                    if (list.isEmpty()) step++ else many.launch(list.toTypedArray())
                }
                "always" -> if (hasLocation(ctx) && !hasBackgroundLocation(ctx) && Build.VERSION.SDK_INT >= 29) {
                    one.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                } else step++
                "files" -> if (Build.VERSION.SDK_INT >= 30 && !hasFileAccess(ctx)) {
                    page.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, mine))
                } else step++
                "usage" -> if (!hasUsageAccess(ctx)) page.launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) else step++
                "battery" -> if (!all.first { it.id == "battery" }.granted(ctx)) {
                    page.launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, mine))
                } else step++
                "install" -> if (!AppUpdate.canInstall(ctx)) {
                    page.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, mine))
                } else step++
                "overlay" -> if (!Settings.canDrawOverlays(ctx)) {
                    page.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, mine))
                } else step++
                "screen" -> if (!ScreenService.enabled(ctx)) page.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) else step++
                else -> step++
            }
        }.onFailure { step++ }
    }

    AlertDialog(
        onDismissRequest = {},
        title = { Text("Permessi di MLControl") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Tocca Concedi: le richieste arrivano una dopo l'altra. Nelle pagine di Android attiva la voce e torna indietro.")
                all.forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val ok = step.let { item.granted(ctx) } // si rilegge dopo ogni richiesta
                        Checkbox(ok || wants(item.id), {
                            val set = chosen.split(",").filter { s -> s.isNotEmpty() && s != item.id }
                            chosen = (if (it) set + item.id else set).joinToString(",")
                        }, enabled = !ok)
                        Column {
                            Text(item.title)
                            Text(if (ok) "Concesso" else item.note, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                queue = (listOf("runtime") + listOf("always", "files", "usage", "battery", "install", "overlay", "screen").filter { wants(it) }).joinToString(",")
                step = 0
            }) { Text("Concedi") }
        },
        dismissButton = { TextButton(onClick = { finish() }) { Text("Salta") } }
    )
}
