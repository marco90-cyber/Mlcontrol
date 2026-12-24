package com.marco.mlcontrol

import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class Request(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val input: InputStream,
    val length: Long
)

class Response(
    val code: Int,
    val type: String,
    val headers: Map<String, String>,
    val length: Long?,
    val write: (OutputStream) -> Unit
) {
    constructor(code: Int, type: String, headers: Map<String, String>, body: ByteArray) :
        this(code, type, headers, body.size.toLong(), { it.write(body) })

    companion object {
        fun text(code: Int, text: String) = Response(code, "text/plain; charset=utf-8", emptyMap(), text.toByteArray())
        fun json(json: String) = Response(200, "application/json; charset=utf-8", emptyMap(), json.toByteArray())
    }
}

/** Piccolo server HTTP. La pagina è libera, i dati richiedono la chiave nell'intestazione X-Key. */
class WebServer(
    private val key: () -> String,
    private val info: () -> String,
    private val ring: (Boolean) -> Unit,
    private val files: (Request) -> Response,
    private val camera: (Request) -> Response,
    private val commands: (Request) -> Response,
    private val mic: () -> Response,
    private val log: () -> String,
    private val extra: (Request) -> Response,
    private val seen: (String, String, String, Map<String, String>, Boolean) -> Unit
) {
    private var socket: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(8)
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
                c.soTimeout = 30000
                val input = c.getInputStream().buffered()
                val first = readLine(input).split(" ")
                if (first.size < 2) return
                val headers = HashMap<String, String>()
                for (i in 1..60) {
                    val line = readLine(input)
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) headers[line.substring(0, colon).lowercase()] = line.substring(colon + 1).trim()
                }
                val method = first[0]
                val path = first[1].substringBefore('?')
                val query = first[1].substringAfter('?', "").split('&').filter { '=' in it }.associate {
                    it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
                }
                if (method == "GET" && path == "/") return reply(c, Response(200, "text/html; charset=utf-8", emptyMap(), PAGE.toByteArray()))

                // il cookie vale solo per scaricare: ogni modifica richiede l'intestazione
                var given = headers["x-key"]
                if (given == null && method == "GET" && path == "/api/files/download") {
                    given = headers["cookie"]?.split(';')?.map { it.trim() }
                        ?.firstOrNull { it.startsWith("mlc=") }?.substring(4)
                }
                val ip = c.inetAddress.hostAddress ?: "?"
                val now = System.currentTimeMillis()
                val (count, since) = failures[ip] ?: (0 to now)
                if (count >= 10 && now - since < 5 * 60000) return reply(c, Response.text(429, "Troppi tentativi"))
                if (given == null || !MessageDigest.isEqual(given.toByteArray(), key().toByteArray())) {
                    if (given != null) {
                        failures[ip] = if (count >= 10) 1 to now else (count + 1) to now
                        seen(ip, method, path, query, false)
                    }
                    return reply(c, Response.text(401, "Chiave errata"))
                }
                failures.remove(ip)
                seen(ip, method, path, query, true)

                val length = headers["content-length"]?.toLongOrNull() ?: -1
                val response = when {
                    method == "GET" && path == "/api/info" -> Response.json(info())
                    method == "POST" && path == "/api/ring" -> { ring(true); Response.text(200, "ok") }
                    method == "POST" && path == "/api/stop" -> { ring(false); Response.text(200, "ok") }
                    path == "/api/files" || path.startsWith("/api/files/") ->
                        runCatching { files(Request(method, path, query, input, length)) }
                            .getOrElse { Response.text(500, "Operazione non riuscita") }
                    method == "GET" && path.startsWith("/api/camera/") ->
                        runCatching { camera(Request(method, path, query, input, length)) }
                            .getOrElse { Response.text(500, "Fotocamera non disponibile") }
                    path.startsWith("/api/cmd/") ->
                        runCatching { commands(Request(method, path, query, input, length)) }
                            .getOrElse { Response.text(500, "Comando non riuscito") }
                    method == "GET" && path == "/api/mic" -> mic()
                    listOf("/api/net", "/api/server", "/api/screen", "/api/apps", "/api/guard").any { path.startsWith(it) } ->
                        runCatching { extra(Request(method, path, query, input, length)) }
                            .getOrElse { Response.text(500, "Operazione non riuscita") }
                    method == "GET" && path == "/api/log" -> Response.json(log())
                    else -> Response.text(404, "Non trovato")
                }
                reply(c, response)
            }
        }
    }

    private fun reply(c: Socket, r: Response) {
        val head = StringBuilder("HTTP/1.1 ${r.code} OK\r\nContent-Type: ${r.type}\r\n")
        r.length?.let { head.append("Content-Length: $it\r\n") }
        r.headers.forEach { head.append("${it.key}: ${it.value}\r\n") }
        head.append("Cache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n")
        val out = c.getOutputStream().buffered()
        out.write(head.toString().toByteArray())
        r.write(out)
        out.flush()
    }
}
