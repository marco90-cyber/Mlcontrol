package com.marco.mlcontrol

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.marco.mltheme.MLGroup

/** I telefoni salvati: si entra, si esce, si aggiungono e si modificano. */
@Composable
fun ServerList(current: Long, onSelect: (Server?) -> Unit) {
    val ctx = LocalContext.current
    var list by remember { mutableStateOf(Servers.all(ctx)) }
    var editing by remember { mutableStateOf<Server?>(null) }

    fun store(new: List<Server>) {
        list = new
        Servers.save(ctx, new)
    }

    if (list.isNotEmpty()) MLGroup("I miei telefoni") {
        list.forEach { s ->
            Row(
                Modifier.fillMaxWidth().clickable { onSelect(s) }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(s.id == current, { onSelect(s) })
                Column(Modifier.weight(1f)) {
                    Text(s.name)
                    Text(listOf(s.local, s.tail).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
                IconButton({ editing = s }) { Icon(Icons.Outlined.Edit, "Modifica") }
            }
        }
    }

    val e = editing
    if (e == null) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ editing = Server(0, "", "", "", "") }, Modifier.fillMaxWidth()) { Text("Aggiungi un telefono") }
            if (current != 0L) OutlinedButton({ onSelect(null) }, Modifier.fillMaxWidth()) { Text("Scollegati") }
        }
    } else HeroCard {
        Text(if (e.id == 0L) "Nuovo telefono" else "Modifica", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(e.name, { editing = e.copy(name = it) }, Modifier.fillMaxWidth(), label = { Text("Nome") }, singleLine = true)
        OutlinedTextField(e.local, { editing = e.copy(local = it) }, Modifier.fillMaxWidth(), label = { Text("Indirizzo di casa") }, singleLine = true)
        OutlinedTextField(e.tail, { editing = e.copy(tail = it) }, Modifier.fillMaxWidth(), label = { Text("Indirizzo Tailscale (facoltativo)") }, singleLine = true)
        OutlinedTextField(e.key, { editing = e.copy(key = it) }, Modifier.fillMaxWidth(), label = { Text("Chiave di accesso") }, singleLine = true)
        Button(
            onClick = {
                val saved = e.copy(
                    id = if (e.id == 0L) System.currentTimeMillis() else e.id,
                    name = e.name.trim().ifEmpty { "Telefono ${list.size + 1}" },
                    local = Servers.clean(e.local), tail = Servers.clean(e.tail), key = e.key.trim().lowercase()
                )
                store(if (e.id == 0L) list + saved else list.map { if (it.id == saved.id) saved else it })
                editing = null
                onSelect(saved)
            },
            enabled = (e.local.isNotBlank() || e.tail.isNotBlank()) && e.key.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Salva e collega") }
        TextButton({ editing = null }, Modifier.fillMaxWidth()) { Text("Annulla") }
        if (e.id != 0L) TextButton({
            store(list.filter { it.id != e.id })
            editing = null
            if (e.id == current) onSelect(null)
        }, Modifier.fillMaxWidth()) { Text("Elimina", color = MaterialTheme.colorScheme.error) }
    }
}
