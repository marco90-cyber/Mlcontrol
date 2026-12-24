/*
 * Gestione file adattata da FileBrowser.kt di Homedroid (https://github.com/sudiptacmd/homedroid),
 * di Sudipta Goswami. Licenza GPL-3.0. Modificata per MLControl il 23/12/2026.
 */
package com.marco.mlcontrol

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLEncoder
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

fun hasFileAccess(ctx: Context) =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else granted(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE)

/** La memoria del telefono vista dal browser: niente può uscire dalla cartella principale. */
class FileBrowser(private val ctx: Context) {
    @Suppress("DEPRECATION")
    private val root: File get() = Environment.getExternalStorageDirectory()

    fun handle(r: Request): Response {
        if (!prefs(ctx).getBoolean("files", false)) return Response.text(403, "Accesso ai file spento sul telefono")
        if (!hasFileAccess(ctx)) return Response.text(403, "Manca il permesso per i file sul telefono")
        val op = r.method to r.path.removePrefix("/api/files")
        val onLink = op == ("POST" to "/move") || op == ("DELETE" to "")
        val f = resolve(r.query["path"].orEmpty(), follow = !onLink) ?: return Response.text(403, "Percorso non consentito")
        val base = root.canonicalFile
        return when (op) {
            "GET" to "" -> list(f)
            "GET" to "/download" -> download(f)
            "GET" to "/space" -> space(base)
            "PUT" to "" -> upload(r, f)
            "POST" to "/mkdir" ->
                if (f.exists()) Response.text(409, "Esiste già")
                else if (f.mkdirs()) Response.text(200, "ok") else Response.text(500, "Cartella non creata")
            "POST" to "/move" -> {
                val to = resolve(r.query["to"].orEmpty(), follow = false) ?: return Response.text(403, "Percorso non consentito")
                when {
                    f == base || !Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS) -> Response.text(404, "Niente da spostare")
                    to.exists() -> Response.text(409, "Esiste già")
                    f.renameTo(to) -> Response.text(200, "ok")
                    else -> Response.text(500, "Spostamento non riuscito")
                }
            }
            "DELETE" to "" ->
                if (f == base) Response.text(403, "La cartella principale non si elimina")
                else { deleteTree(f.toPath()); Response.text(200, "ok") }
            else -> Response.text(404, "Non trovato")
        }
    }

    /** [rel] dentro la cartella principale, o null se porta fuori con ".." o un collegamento. */
    private fun resolve(rel: String, follow: Boolean): File? {
        val base = root.canonicalFile
        fun inside(f: File) = f == base || f.path.startsWith(base.path + "/")
        val path = File(base, rel.trimStart('/')).toPath().normalize().toFile()
        if (path == base || path.parentFile == null) return base.takeIf { inside(path.canonicalFile) }
        val f = File(path.parentFile!!.canonicalFile, path.name)
        if (!inside(f)) return null
        return if (!follow) f else f.canonicalFile.takeIf(::inside)
    }

    private fun list(dir: File): Response {
        if (!dir.isDirectory) return Response.text(404, "Cartella non trovata")
        val entries = dir.listFiles().orEmpty()
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            .map { f ->
                JSONObject().put("name", f.name).put("dir", f.isDirectory)
                    .put("size", if (f.isDirectory) 0 else f.length()).put("modified", f.lastModified())
            }
        return Response.json(JSONObject().put("free", dir.usableSpace).put("entries", JSONArray(entries)).toString())
    }

    /** Spazio totale, per tipo di file e i file più grandi. */
    private fun space(base: File): Response {
        val kinds = linkedMapOf(
            "Foto" to setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "dng"),
            "Video" to setOf("mp4", "mkv", "mov", "avi", "webm", "3gp"),
            "Audio" to setOf("mp3", "m4a", "ogg", "opus", "flac", "wav", "aac"),
            "Documenti" to setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "odt"),
            "App e archivi" to setOf("apk", "xapk", "zip", "rar", "7z")
        )
        val sums = HashMap<String, Long>()
        val biggest = java.util.PriorityQueue<Pair<Long, String>>(11, compareBy<Pair<Long, String>> { it.first })
        Files.walkFileTree(base.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                val ext = file.fileName.toString().substringAfterLast('.', "").lowercase()
                val kind = kinds.entries.firstOrNull { ext in it.value }?.key ?: "Altro"
                sums[kind] = (sums[kind] ?: 0) + attrs.size()
                biggest.add(attrs.size() to base.toPath().relativize(file).toString())
                if (biggest.size > 10) biggest.poll()
                return FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
            override fun postVisitDirectory(dir: Path, exc: IOException?) = FileVisitResult.CONTINUE
        })
        val (free, total) = storage()
        val general = listOf("Totale" to bytesText(total), "Occupato" to bytesText(total - free), "Libero" to bytesText(free))
        val types = (kinds.keys + "Altro").map { it to bytesText(sums[it] ?: 0) }
        val top = biggest.sortedByDescending { it.first }.map { it.second to bytesText(it.first) }
        val all = listOf(rows("Spazio", general), rows("Per tipo", types), rows("File più grandi", top))
        return Response.json(JSONArray(all).toString())
    }

    private fun attachment(name: String) = mapOf(
        "Content-Disposition" to "attachment; filename*=UTF-8''" + URLEncoder.encode(name, "UTF-8").replace("+", "%20")
    )

    private fun download(f: File): Response {
        if (f.isDirectory) {
            val name = if (f == root.canonicalFile) "telefono" else f.name
            return Response(200, "application/zip", attachment("$name.zip"), null) { zip(f, it) }
        }
        if (!f.isFile) return Response.text(404, "File non trovato")
        return Response(200, "application/octet-stream", attachment(f.name), f.length()) { out ->
            FileInputStream(f).use { it.copyTo(out, 1 shl 16) }
        }
    }

    private fun zip(dir: File, out: OutputStream) {
        val zos = ZipOutputStream(out)
        val start = dir.toPath()
        Files.walkFileTree(start, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile) {
                    zos.putNextEntry(ZipEntry(start.relativize(file).toString()))
                    Files.copy(file, zos)
                    zos.closeEntry()
                }
                return FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
        })
        zos.finish()
    }

    /** Scrive in un file temporaneo mentre arriva; non sovrascrive mai un file esistente. */
    private fun upload(r: Request, target: File): Response {
        val parent = target.parentFile ?: return Response.text(403, "Percorso non consentito")
        if (r.length < 0 || r.length > parent.usableSpace) return Response.text(413, "Spazio insufficiente")
        parent.mkdirs()
        val part = File.createTempFile("mlc", ".part", parent)
        try {
            val complete = part.outputStream().use { r.input.copyExactly(it, r.length) }
            if (!complete) return Response.text(400, "Trasferimento interrotto")
            var dest = target
            var n = 1
            while (dest.exists()) {
                val ext = if (target.extension.isEmpty()) "" else "." + target.extension
                dest = File(parent, "${target.nameWithoutExtension} (${n++})$ext")
            }
            if (!part.renameTo(dest)) return Response.text(500, "File non salvato")
            return Response.text(200, "ok")
        } finally {
            part.delete()
        }
    }

    private fun InputStream.copyExactly(out: OutputStream, length: Long): Boolean {
        val buf = ByteArray(1 shl 16)
        var left = length
        while (left > 0) {
            val n = read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) return false
            out.write(buf, 0, n)
            left -= n
        }
        return true
    }

    /** Elimina senza seguire i collegamenti. */
    private fun deleteTree(path: Path) {
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }
}
