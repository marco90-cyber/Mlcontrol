package com.marco.mlcontrol

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.nio.ByteBuffer

/** Un file o una cartella del telefono controllato; [path] parte dalla memoria principale. */
class RemoteFile(val name: String, val path: String, val dir: Boolean, val size: Long, val modified: Long) {
    val ext = if (dir) "" else name.substringAfterLast('.', "").lowercase()
    val image get() = ext in setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "bmp")
}

class RemoteFolder(val free: Long, val entries: List<RemoteFile>)

fun childPath(dir: String, name: String) = if (dir.isEmpty()) name else "$dir/$name"

private fun enc(text: String) = URLEncoder.encode(text, "UTF-8")

private fun HttpURLConnection.answer(): String {
    if (responseCode == 401) throw BadKey()
    if (responseCode != 200) error(errorStream?.bufferedReader()?.readText()?.take(200) ?: "Errore $responseCode")
    return inputStream.bufferedReader().readText()
}

/** Le operazioni sui file del telefono controllato. Da chiamare fuori dal thread della grafica. */
object FileApi {
    private fun change(ctx: Context, method: String, path: String) {
        val c = openServer(ctx, path, post = true) {
            it.requestMethod = method
            it.readTimeout = 60000
        }
        try { c.answer() } finally { c.disconnect() }
    }

    fun list(ctx: Context, dir: String): RemoteFolder {
        val o = JSONObject(call(ctx, "/api/files?path=" + enc(dir)))
        val a = o.getJSONArray("entries")
        return RemoteFolder(o.getLong("free"), (0 until a.length()).map {
            val e = a.getJSONObject(it)
            val name = e.getString("name")
            RemoteFile(name, childPath(dir, name), e.getBoolean("dir"), e.getLong("size"), e.getLong("modified"))
        })
    }

    fun mkdir(ctx: Context, path: String) = change(ctx, "POST", "/api/files/mkdir?path=" + enc(path))
    fun move(ctx: Context, from: String, to: String) = change(ctx, "POST", "/api/files/move?path=${enc(from)}&to=${enc(to)}")
    fun delete(ctx: Context, path: String) = change(ctx, "DELETE", "/api/files?path=" + enc(path))

    private suspend fun copy(input: InputStream, out: OutputStream, step: (Long) -> Unit) {
        val buffer = ByteArray(1 shl 16)
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buffer)
            if (n < 0) return
            out.write(buffer, 0, n)
            step(n.toLong())
        }
    }

    suspend fun upload(ctx: Context, item: Upload, dir: String, step: (Long) -> Unit) {
        if (item.size < 0) error("${item.path}: dimensione sconosciuta")
        val c = openServer(ctx, "/api/files?path=" + enc(childPath(dir, item.path)), post = true) {
            it.requestMethod = "PUT"
            it.doOutput = true
            it.readTimeout = 60000
            it.setFixedLengthStreamingMode(item.size)
        }
        try {
            val input = ctx.contentResolver.openInputStream(item.uri) ?: error("${item.path}: file non leggibile")
            input.use { from -> c.outputStream.use { copy(from, it, step) } }
            c.answer()
        } finally {
            c.disconnect()
        }
    }

    /** Copia temporanea su questo telefono, per aprire il file con un'altra app. */
    suspend fun fetch(ctx: Context, file: RemoteFile, step: (Long) -> Unit): File {
        val folder = File(ctx.cacheDir, "open").apply { deleteRecursively(); mkdirs() }
        val target = File(folder, file.name)
        val c = openServer(ctx, "/api/files/download?path=" + enc(file.path))
        try {
            if (c.responseCode != 200) c.answer()
            c.inputStream.use { from -> target.outputStream().use { copy(from, it, step) } }
            if (target.length() != file.size) error("Trasferimento interrotto")
            return target
        } finally {
            c.disconnect()
        }
    }

    /** Foto ridotta alla misura dello schermo e già raddrizzata. */
    fun picture(ctx: Context, file: RemoteFile): Bitmap {
        val bytes = callBytes(ctx, "/api/files/download?path=" + enc(file.path))
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                val scale = 2400f / maxOf(info.size.width, info.size.height)
                if (scale < 1f) decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1)
                )
            }
        }
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        val options = BitmapFactory.Options().apply { inSampleSize = (maxOf(size.outWidth, size.outHeight) / 2400 + 1) }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: error("Immagine non valida")
    }

    /** Scarica in Download con il gestore di Android; le cartelle arrivano in zip. */
    fun download(ctx: Context, file: RemoteFile) {
        val p = prefs(ctx)
        val url = "http://${p.getString("host", "")}:$PORT/api/files/download?path=" + enc(file.path)
        val request = DownloadManager.Request(Uri.parse(url))
            .addRequestHeader("X-Key", p.getString("remoteKey", "").orEmpty())
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, if (file.dir) file.name + ".zip" else file.name)
        ctx.getSystemService(DownloadManager::class.java).enqueue(request)
    }
}

fun openWith(ctx: Context, file: File) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".appupdate", file)
    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(view, file.name))
}

/** Un file di questo telefono da caricare; [path] è relativo alla cartella di arrivo. */
class Upload(val uri: Uri, val path: String, val size: Long)

fun pickedFile(ctx: Context, uri: Uri): Upload {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    var size = -1L
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
        if (it.moveToFirst()) {
            it.getString(0)?.let { found -> name = found }
            if (!it.isNull(1)) size = it.getLong(1)
        }
    }
    if (size < 0) size = runCatching { ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() ?: -1
    return Upload(uri, name.replace('/', '_'), size)
}

/** Tutti i file di una cartella scelta, con le sottocartelle. */
fun pickedFolder(ctx: Context, tree: Uri): List<Upload> {
    val found = ArrayList<Upload>()
    val columns = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE
    )
    fun walk(id: String, path: String) {
        ctx.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), columns, null, null, null)?.use {
            while (it.moveToNext()) {
                val child = it.getString(0)
                val name = childPath(path, it.getString(1).replace('/', '_'))
                if (it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) walk(child, name)
                else found += Upload(DocumentsContract.buildDocumentUriUsingTree(tree, child), name, if (it.isNull(3)) -1 else it.getLong(3))
            }
        }
    }
    val id = DocumentsContract.getTreeDocumentId(tree)
    val root = DocumentsContract.buildDocumentUriUsingTree(tree, id)
    val name = ctx.contentResolver.query(root, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Cartella"
    walk(id, name.replace('/', '_'))
    return found
}
