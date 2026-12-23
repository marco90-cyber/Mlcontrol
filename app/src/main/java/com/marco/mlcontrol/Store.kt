package com.marco.mlcontrol

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

const val PORT = 8765

fun prefs(ctx: Context) = ctx.getSharedPreferences("mlcontrol", Context.MODE_PRIVATE)

/** Chiave di accesso: creata una volta, senza caratteri che si confondono. */
fun accessKey(ctx: Context): String {
    prefs(ctx).getString("key", null)?.let { return it }
    return newKey(ctx)
}

fun newKey(ctx: Context): String {
    val chars = "abcdefghjkmnpqrstuvwxyz23456789"
    val random = SecureRandom()
    val key = (1..8).map { chars[random.nextInt(chars.length)] }.joinToString("")
    prefs(ctx).edit().putString("key", key).apply()
    return key
}

object Alerts {
    private const val MAX = 50

    @Synchronized
    fun all(ctx: Context): JSONArray = JSONArray(prefs(ctx).getString("alerts", "[]"))

    @Synchronized
    fun add(ctx: Context, text: String) {
        val old = all(ctx)
        val now = System.currentTimeMillis()
        val list = (0 until old.length()).map { old.getJSONObject(it) }.takeLast(MAX - 1) +
            JSONObject().put("id", now).put("time", now).put("text", text)
        prefs(ctx).edit().putString("alerts", JSONArray(list).toString()).apply()
    }
}
