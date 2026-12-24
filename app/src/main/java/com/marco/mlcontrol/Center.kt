package com.marco.mlcontrol

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Server Center: stato del servizio, eventi, avvisi, diagnostica. */
object Center {
    private fun yes(value: Boolean) = if (value) "Sì" else "No"

    private fun sections(ctx: Context): JSONArray {
        val running = ServerService.running.value
        val up = (System.currentTimeMillis() - ServerService.startedAt) / 60000
        val state = listOf(
            "Servizio" to if (running) "Attivo" else "Spento",
            "Acceso da" to if (running) "${up / 60} h ${up % 60} min" else "-",
            "Versione" to AppUpdate.installedName(ctx),
            "Porta" to PORT.toString(),
            "Avvio automatico" to yes(prefs(ctx).getBoolean("autostart", false)),
            "Memoria usata dall'app" to bytesText(Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() })
        )
        val permissions = listOf(
            "Posizione" to yes(hasLocation(ctx)),
            "Posizione sempre" to yes(hasBackgroundLocation(ctx)),
            "Fotocamera" to yes(hasCamera(ctx)),
            "Microfono" to yes(hasMic(ctx)),
            "File" to yes(hasFileAccess(ctx)),
            "Utilizzo delle app" to yes(hasUsageAccess(ctx)),
            "Aggiornamento da remoto" to yes(AppUpdate.canInstall(ctx))
        )
        return JSONArray(listOf(rows("Stato del server", state), rows("Permessi", permissions)))
    }

    fun data(ctx: Context): JSONObject {
        val alerts = JSONArray(ALERT_TYPES.map { JSONObject().put("id", it.first).put("name", it.second).put("on", alertOn(ctx, it.first)) })
        return JSONObject().put("sections", sections(ctx)).put("events", serverEvents.all(ctx))
            .put("access", AccessLog.all(ctx)).put("alerts", alerts)
    }

    private fun report(ctx: Context): String {
        val time = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ITALY)
        val out = StringBuilder("MLControl - rapporto del ${time.format(Date())}\n")
        out.append("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n")
        val b = battery(ctx)
        out.append("Batteria ${b.level}%, ${b.temp.toInt()} °C\n")
        val (free, total) = storage()
        out.append("Memoria libera ${bytesText(free)} di ${bytesText(total)}\n")
        for (list in listOf(sections(ctx), Net.sections(ctx))) for (i in 0 until list.length()) {
            val s = list.getJSONObject(i)
            out.append("\n== ${s.getString("title")} ==\n")
            val r = s.getJSONArray("rows")
            for (j in 0 until r.length()) {
                val row = r.getJSONArray(j)
                out.append("${row.getString(0)}: ${row.getString(1).replace("\n", ", ")}\n")
            }
        }
        for ((title, log) in listOf("Eventi del server" to serverEvents.all(ctx), "Disconnessioni" to netHistory.all(ctx))) {
            out.append("\n== $title ==\n")
            for (i in maxOf(0, log.length() - 30) until log.length()) {
                val e = log.getJSONObject(i)
                out.append("${time.format(Date(e.getLong("time")))} ${e.getString("text")}\n")
            }
        }
        return out.toString()
    }

    fun handle(ctx: Context, r: Request, restart: () -> Unit): Response = when (r.method to r.path) {
        "GET" to "/api/server" -> Response.json(data(ctx).toString())
        "GET" to "/api/server/report" -> Response.text(200, report(ctx))
        "POST" to "/api/server/restart" -> { restart(); Response.text(200, "Riavvio del servizio: torna tra pochi secondi") }
        "POST" to "/api/server/alert" -> {
            val id = r.query["id"].orEmpty()
            if (ALERT_TYPES.none { it.first == id }) Response.text(404, "Avviso sconosciuto")
            else {
                prefs(ctx).edit().putBoolean("alert_$id", r.query["on"] == "1").apply()
                Response.text(200, "ok")
            }
        }
        else -> Response.text(404, "Non trovato")
    }
}
