package com.marco.mlcontrol

import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Piccolo server HTTP. La pagina è libera, i dati richiedono la chiave nell'intestazione X-Key. */
class WebServer(
    private val key: () -> String,
    private val info: () -> String,
    private val ring: (Boolean) -> Unit
) {
    private var socket: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(4)
    private val failures = ConcurrentHashMap<String, Pair<Int, Long>>()

    fun start() {
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(PORT))
        socket = s
        Thread {
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: continue
                runCatching { pool.execute { handle(client) } }.onFailure { client.close() }
            }
        }.start()
    }

    fun stop() {
        runCatching { socket?.close() }
        pool.shutdownNow()
    }

    private fun readLine(input: InputStream): String {
        val out = StringBuilder()
        while (out.length < 4096) {
            val c = input.read()
            if (c < 0 || c == '\n'.code) break
            if (c != '\r'.code) out.append(c.toChar())
        }
        return out.toString()
    }

    private fun handle(client: Socket) {
        runCatching {
            client.use { c ->
                c.soTimeout = 5000
                val input = c.getInputStream().buffered()
                val first = readLine(input).split(" ")
                if (first.size < 2) return
                var given: String? = null
                for (i in 1..50) {
                    val line = readLine(input)
                    if (line.isEmpty()) break
                    if (line.startsWith("x-key:", ignoreCase = true)) given = line.substring(6).trim()
                }
                val (method, path) = first[0] to first[1]
                if (method == "GET" && path == "/") return reply(c, 200, "text/html", PAGE)

                val ip = c.inetAddress.hostAddress ?: "?"
                val now = System.currentTimeMillis()
                val (count, since) = failures[ip] ?: (0 to now)
                if (count >= 10 && now - since < 5 * 60000) return reply(c, 429, "text/plain", "Troppi tentativi")
                if (given == null || !MessageDigest.isEqual(given!!.toByteArray(), key().toByteArray())) {
                    if (given != null) failures[ip] = if (count >= 10) 1 to now else (count + 1) to now
                    return reply(c, 401, "text/plain", "Chiave errata")
                }
                failures.remove(ip)

                when {
                    method == "GET" && path == "/api/info" -> reply(c, 200, "application/json", info())
                    method == "POST" && path == "/api/ring" -> { ring(true); reply(c, 200, "text/plain", "ok") }
                    method == "POST" && path == "/api/stop" -> { ring(false); reply(c, 200, "text/plain", "ok") }
                    else -> reply(c, 404, "text/plain", "Non trovato")
                }
            }
        }
    }

    private fun reply(c: Socket, code: Int, type: String, body: String) {
        val bytes = body.toByteArray()
        val head = "HTTP/1.1 $code OK\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\nConnection: close\r\n\r\n"
        c.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
    }
}
