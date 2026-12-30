package com.marco.mlcontrol

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

/** Quale indirizzo risponde: "In casa", "Con Tailscale" o null. */
private fun reach(s: Server): String? = listOf(s.local to "Raggiungibile in casa", s.tail to "Raggiungibile con Tailscale").firstOrNull { (host, _) ->
    host.isNotEmpty() && runCatching { Socket().use { it.connect(InetSocketAddress(host, PORT), 2500) } }.isSuccess
}?.second

/** I telefoni salvati: si entra, si esce, si aggiungono e si modificano. */
@Composable
fun ServerList(current: Long, onSelect: (Server?) -> Unit) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var list by remember(Servers.changed.intValue) { mutableStateOf(Servers.all(ctx)) }
    var editing by remember { mutableStateOf<Server?>(null) }
    var deleting by remember { mutableStateOf<Server?>(null) }
    val found = remember { mutableStateMapOf<Long, String>() }

    fun store(new: List<Server>) {
        list = new
        Servers.save(ctx, new)
    }
    LaunchedEffect(list) {
        found.clear()
        list.forEach { s -> launch { found[s.id] = withContext(Dispatchers.IO) { reach(s) } ?: "Non raggiungibile" } }
    }

    if (list.isEmpty()) HeroCard {
        Text("Aggiungi il primo telefono", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text("Apri MlServer sul telefono da controllare: nella pagina Controllo trovi indirizzo e chiave.")
    }
    list.forEach { s ->
        val on = s.id == current
        Surface(
            { onSelect(s) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), shape = RoundedCornerShape(28.dp),
            color = if (on) colors.primaryContainer else colors.surfaceContainerHigh, contentColor = if (on) colors.onPrimaryContainer else colors.onSurface
        ) {
            Row(Modifier.padding(start = 18.dp, top = 18.dp, bottom = 18.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).background(if (on) colors.primary else colors.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Smartphone, null, tint = if (on) colors.onPrimary else colors.onSecondaryContainer)
                }
                Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                    Text(s.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(listOf(s.local, s.tail).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    val state = found[s.id]
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(if (state == null) colors.outline else if (state.startsWith("Non")) colors.error else colors.primary, CircleShape))
                        Text((if (on) "In uso · " else "") + (state ?: "Controllo…"), style = MaterialTheme.typography.labelMedium)
                    }
                }
                IconButton({ editing = s }) { Icon(Icons.Outlined.Edit, "Modifica ${s.name}") }
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ editing = Server(0, "", "", "", "") }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Icon(Icons.Outlined.Add, null)
            Spacer(Modifier.width(8.dp))
            Text("Aggiungi un telefono")
        }
        if (current != 0L) OutlinedButton({ onSelect(null) }, Modifier.fillMaxWidth()) { Text("Scollegati") }
    }

    editing?.let { e ->
        val shape = RoundedCornerShape(16.dp)
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (e.id == 0L) "Nuovo telefono" else "Modifica telefono") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(e.name, { editing = e.copy(name = it) }, Modifier.fillMaxWidth(), label = { Text("Nome") }, singleLine = true, shape = shape)
                    OutlinedTextField(e.local, { editing = e.copy(local = it) }, Modifier.fillMaxWidth(), label = { Text("Indirizzo di casa (si aggiorna da solo)") }, singleLine = true, shape = shape)
                    OutlinedTextField(e.tail, { editing = e.copy(tail = it) }, Modifier.fillMaxWidth(), label = { Text("Tailscale (facoltativo)") }, singleLine = true, shape = shape)
                    OutlinedTextField(e.key, { editing = e.copy(key = it) }, Modifier.fillMaxWidth(), label = { Text("Chiave di accesso") }, singleLine = true, shape = shape)
                    if (e.id != 0L) TextButton({ editing = null; deleting = e }) { Text("Elimina telefono", color = colors.error) }
                }
            },
            confirmButton = {
                TextButton({
                    val saved = e.copy(
                        id = if (e.id == 0L) System.currentTimeMillis() else e.id,
                        name = e.name.trim().ifEmpty { "Telefono ${list.size + 1}" },
                        local = Servers.clean(e.local), tail = Servers.clean(e.tail), key = e.key.trim().lowercase()
                    )
                    store(if (e.id == 0L) list + saved else list.map { if (it.id == saved.id) saved else it })
                    editing = null
                    onSelect(saved)
                }, enabled = (e.local.isNotBlank() || e.tail.isNotBlank()) && e.key.isNotBlank()) { Text("Salva e collega") }
            },
            dismissButton = { TextButton({ editing = null }) { Text("Annulla") } }
        )
    }
    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Eliminare ${s.name}?") },
            text = { Text("Si toglie solo dalla lista di questa app. Per ricollegarlo serviranno di nuovo indirizzo e chiave.") },
            confirmButton = {
                TextButton({
                    store(list.filter { it.id != s.id })
                    deleting = null
                    if (s.id == current) onSelect(null)
                }) { Text("Elimina", color = colors.error) }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Annulla") } }
        )
    }
}
