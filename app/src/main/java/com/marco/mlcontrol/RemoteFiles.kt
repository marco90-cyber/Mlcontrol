package com.marco.mlcontrol

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.net.Uri
import android.os.Environment
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject

/** Il gestore file del telefono controllato, dentro l'app (è la stessa pagina del browser). */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun RemoteFiles(back: () -> Unit) {
    val ctx = LocalContext.current
    val host = remember { prefs(ctx).getString("host", "").orEmpty() }
    val key = remember { prefs(ctx).getString("remoteKey", "").orEmpty() }
    var chosen by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) {
        chosen?.onReceiveValue(it.toTypedArray())
        chosen = null
    }
    BackHandler { back() }
    AndroidView(
        modifier = Modifier.fillMaxSize().systemBarsPadding(),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        view.evaluateJavascript("embed(" + JSONObject.quote(key) + ")", null)
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
                        chosen?.onReceiveValue(null)
                        chosen = callback
                        pick.launch("*/*")
                        return true
                    }
                }
                setDownloadListener { url, _, disposition, type, _ ->
                    runCatching {
                        val name = disposition?.substringAfter("UTF-8''", "")?.takeIf { it.isNotEmpty() }
                            ?.let { Uri.decode(it) } ?: URLUtil.guessFileName(url, disposition, type)
                        val request = DownloadManager.Request(Uri.parse(url))
                            .addRequestHeader("X-Key", key)
                            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                        context.getSystemService(DownloadManager::class.java).enqueue(request)
                        Toast.makeText(context, "Scarico $name in Download", Toast.LENGTH_SHORT).show()
                    }.onFailure { Toast.makeText(context, "Download non riuscito", Toast.LENGTH_SHORT).show() }
                }
                loadUrl("http://$host:$PORT/")
            }
        },
        onRelease = { it.destroy() }
    )
}
