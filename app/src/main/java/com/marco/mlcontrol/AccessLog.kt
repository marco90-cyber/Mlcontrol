package com.marco.mlcontrol

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Chi si è collegato, quando e cosa ha fatto (ultime 200 voci, solo sul telefono). */
object AccessLog {
    private const val MAX = 200
    private val seen = HashMap<String, Long>()

    @Synchronized
    fun all(ctx: Context): JSONArray = JSONArray(prefs(ctx).getString("log", "[]"))

    @Synchronized
    fun add(ctx: Context, ip: String, text: String) {
        val old = all(ctx)
        val list = (0 until old.length()).map { old.getJSONObject(it) }.takeLast(MAX - 1) +
            JSONObject().put("time", System.currentTimeMillis()).put("ip", ip).put("text", text)
        prefs(ctx).edit().putString("log", JSONArray(list).toString()).apply()
    }

    @Synchronized
    fun request(ctx: Context, ip: String, method: String, path: String, query: Map<String, String>, ok: Boolean) {
        if (!ok) return add(ctx, ip, "Chiave errata")
        val now = System.currentTimeMillis()
        if (now - (seen[ip] ?: 0) > 10 * 60000) add(ctx, ip, "Collegato")
        seen[ip] = now
        val name = query["path"].orEmpty()
        val text = when (method + " " + path) {
            "POST /api/ring" -> "Ha fatto suonare il telefono"
            "POST /api/cmd/torch" -> if (query["on"] == "1") "Torcia accesa" else "Torcia spenta"
            "POST /api/cmd/vibrate" -> "Vibrazione"
            "POST /api/cmd/volume" -> "Volume cambiato"
            "POST /api/cmd/message" -> "Messaggio: " + query["text"].orEmpty().take(80)
            "POST /api/cmd/update" -> "Aggiornamento dell'app"
            "POST /api/server/restart" -> "Riavvio del servizio"
            "POST /api/server/alert" -> "Avvisi automatici cambiati"
            "GET /api/server/report" -> "Ha letto il rapporto"
            "POST /api/screen/tap", "POST /api/screen/swipe" -> return
            "POST /api/screen/fast" -> if (query["on"] == "0") "Schermo fluido spento" else "Ha chiesto lo schermo fluido"
            "POST /api/screen/wake" -> "Ha acceso lo schermo"
            "GET /api/apps" -> "Ha visto le app"
            "POST /api/apps/open" -> "Aperta l'app " + query["package"].orEmpty()
            "POST /api/apps/uninstall" -> "Disinstallazione di " + query["package"].orEmpty()
            "POST /api/apps/install" -> "Installazione di un'app"
            "POST /api/guard/set" -> "Sorveglianza cambiata"
            "GET /api/mic" -> "Ascolto del microfono"
            "GET /api/camera/list" -> "Ha aperto la fotocamera"
            "GET /api/files/download" -> "Scaricato /$name"
            "PUT /api/files" -> "Caricato /$name"
            "DELETE /api/files" -> "Eliminato /$name"
            "POST /api/files/move" -> "Spostato /$name"
            "POST /api/files/mkdir" -> "Nuova cartella /$name"
            else -> return
        }
        add(ctx, ip, text)
    }
}
