package com.marco.mlcontrol

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Un telefono da controllare: indirizzo di casa e, se c'è, indirizzo Tailscale. */
data class Server(val id: Long, val name: String, val local: String, val tail: String, val key: String)

object Servers {
    fun clean(address: String) = address.trim().removePrefix("http://").substringBefore("/").substringBefore(":")

    fun all(ctx: Context): List<Server> {
        val p = prefs(ctx)
        val saved = p.getString("servers", null)
        if (saved == null) {
            // il telefono collegato con la versione precedente diventa il primo della lista
            val host = p.getString("host", "").orEmpty()
            if (host.isEmpty()) return emptyList()
            val first = Server(1, "Il mio telefono", host, "", p.getString("remoteKey", "").orEmpty())
            save(ctx, listOf(first))
            p.edit().putLong("current", 1).apply()
            return listOf(first)
        }
        val a = JSONArray(saved)
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Server(o.getLong("id"), o.getString("name"), o.getString("local"), o.getString("tail"), o.getString("key"))
        }
    }

    fun save(ctx: Context, list: List<Server>) {
        val a = JSONArray(list.map {
            JSONObject().put("id", it.id).put("name", it.name).put("local", it.local).put("tail", it.tail).put("key", it.key)
        })
        prefs(ctx).edit().putString("servers", a.toString()).apply()
    }

    fun current(ctx: Context): Server? {
        val list = all(ctx)
        val id = prefs(ctx).getLong("current", 0)
        return list.firstOrNull { it.id == id }
    }

    /** Sceglie il telefono da usare (null: nessuno). */
    fun select(ctx: Context, server: Server?) {
        val host = server?.let { it.local.ifEmpty { it.tail } }.orEmpty()
        val alt = server?.let { if (it.local.isEmpty()) "" else it.tail }.orEmpty()
        prefs(ctx).edit().putLong("current", server?.id ?: 0).putString("host", host).putString("alt", alt)
            .putString("remoteKey", server?.key.orEmpty()).remove("seen").apply()
    }
}
