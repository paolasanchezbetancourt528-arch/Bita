package com.bitacora.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

class MainActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private lateinit var loader: WebViewAssetLoader

    private var pageLoaded = false
    private var pendingShared: String? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null

    private class Out(val stream: OutputStream, val uri: Uri?, val file: File?)
    private val outs = ConcurrentHashMap<String, Out>()
    private var counter = 0

    companion object {
        private const val HOST = "appassets.androidplatform.net"
        private const val REQ_FILE = 4711
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        loader = WebViewAssetLoader.Builder()
            .setDomain(HOST)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        root = FrameLayout(this)
        root.setBackgroundColor(Color.parseColor("#0B141A"))

        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#0B141A"))
        root.addView(
            web,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        setContentView(root)

        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = false
        s.allowContentAccess = true
        s.mediaPlaybackRequiresUserGesture = false
        s.setSupportZoom(false)
        s.builtInZoomControls = false
        s.textZoom = 100
        s.cacheMode = WebSettings.LOAD_DEFAULT

        web.addJavascriptInterface(Bridge(), "AndroidBridge")

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url
                if (u.host == HOST && u.path != null && u.path!!.startsWith("/shared/")) {
                    val name = u.lastPathSegment ?: return null
                    val f = File(File(cacheDir, "shared"), name)
                    if (!f.exists()) return null
                    return WebResourceResponse("application/octet-stream", null, FileInputStream(f))
                }
                return loader.shouldInterceptRequest(u)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.host == HOST) return false
                openExternal(u.toString())
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                pageLoaded = true
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                val images = params.acceptTypes.any { it.startsWith("image/") }
                val i = Intent(Intent.ACTION_GET_CONTENT)
                i.addCategory(Intent.CATEGORY_OPENABLE)
                i.type = if (images) "image/*" else "*/*"
                if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                return try {
                    startActivityForResult(Intent.createChooser(i, "Elegir archivo"), REQ_FILE)
                    true
                } catch (e: Exception) {
                    fileCallback = null
                    callback.onReceiveValue(null)
                    false
                }
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                customView = view
                customCallback = callback
                view.setBackgroundColor(Color.BLACK)
                root.addView(
                    view,
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                )
                web.visibility = View.GONE
            }

            override fun onHideCustomView() {
                val v = customView ?: return
                root.removeView(v)
                customView = null
                web.visibility = View.VISIBLE
                customCallback?.onCustomViewHidden()
                customCallback = null
            }
        }

        handleIntent(intent)
        web.loadUrl("https://$HOST/assets/index.html")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_FILE) {
            val cb = fileCallback
            fileCallback = null
            if (cb != null) {
                var result: Array<Uri>? = null
                if (resultCode == RESULT_OK && data != null) {
                    val list = ArrayList<Uri>()
                    val clip = data.clipData
                    if (clip != null) {
                        for (k in 0 until clip.itemCount) list.add(clip.getItemAt(k).uri)
                    } else if (data.data != null) {
                        list.add(data.data!!)
                    }
                    if (list.isNotEmpty()) result = list.toTypedArray()
                }
                cb.onReceiveValue(result)
            }
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (customView != null) {
            web.webChromeClient?.onHideCustomView()
            return
        }
        web.evaluateJavascript(
            "(function(){return (window.__androidBack && window.__androidBack()) ? '1' : '0';})()"
        ) { r ->
            if (r == null || !r.contains("1")) {
                moveTaskToBack(true)
            }
        }
    }

    override fun onPause() {
        web.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
    }

    override fun onDestroy() {
        for (o in outs.values) {
            try { o.stream.close() } catch (_: Exception) {}
        }
        outs.clear()
        super.onDestroy()
    }

    private fun openExternal(url: String) {
        try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            i.addCategory(Intent.CATEGORY_BROWSABLE)
            startActivity(i)
        } catch (_: Exception) {
        }
    }

    // ---- Archivos compartidos desde WhatsApp u otras apps ----
    private fun handleIntent(i: Intent?) {
        if (i == null) return
        var uri: Uri? = null
        when (i.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                uri = i.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
            }
            Intent.ACTION_VIEW -> uri = i.data
        }
        if (uri == null) return
        try {
            var name = "chat.zip"
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) {
                    val n = c.getString(idx)
                    if (!n.isNullOrBlank()) name = n
                }
            }
            name = name.replace('/', '_').replace('\\', '_').replace('|', '_')
            val dir = File(cacheDir, "shared")
            dir.mkdirs()
            dir.listFiles()?.forEach { it.delete() }
            val out = File(dir, name)
            contentResolver.openInputStream(uri)?.use { ins ->
                out.outputStream().use { os -> ins.copyTo(os) }
            }
            val url = "https://$HOST/shared/" + Uri.encode(name)
            pendingShared = "$name|$url"
            if (pageLoaded) {
                web.post {
                    web.evaluateJavascript(
                        "window.__openShared && window.__openShared(" +
                            JSONObject.quote(url) + "," + JSONObject.quote(name) + ")", null
                    )
                    pendingShared = null
                }
            }
        } catch (_: Exception) {
        }
    }

    // ---- Puente JS -> Android ----
    inner class Bridge {

        @JavascriptInterface
        fun pendingShared(): String {
            val p = this@MainActivity.pendingShared
            this@MainActivity.pendingShared = null
            return p ?: ""
        }

        @JavascriptInterface
        fun openUrl(url: String) {
            runOnUiThread { openExternal(url) }
        }

        @JavascriptInterface
        fun begin(name: String, mime: String): String {
            return try {
                val safe = name.replace('/', '_').replace('\\', '_').ifBlank { "archivo" }
                val id = "o" + (++counter)
                if (Build.VERSION.SDK_INT >= 29) {
                    val v = ContentValues()
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, safe)
                    v.put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Bitacora")
                    v.put(MediaStore.MediaColumns.IS_PENDING, 1)
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
                        ?: return ""
                    val os = contentResolver.openOutputStream(uri) ?: return ""
                    outs[id] = Out(os, uri, null)
                } else {
                    val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
                    dir.mkdirs()
                    val f = File(dir, safe)
                    outs[id] = Out(f.outputStream(), null, f)
                }
                id
            } catch (e: Exception) {
                ""
            }
        }

        @JavascriptInterface
        fun chunk(id: String, b64: String): Boolean {
            return try {
                val o = outs[id] ?: return false
                o.stream.write(Base64.decode(b64, Base64.DEFAULT))
                true
            } catch (e: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun end(id: String): String {
            val o = outs.remove(id) ?: return ""
            return try {
                o.stream.flush()
                o.stream.close()
                if (o.uri != null) {
                    val v = ContentValues()
                    v.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    contentResolver.update(o.uri, v, null, null)
                    "Descargas/Bitacora"
                } else {
                    o.file?.absolutePath ?: ""
                }
            } catch (e: Exception) {
                ""
            }
        }

        @JavascriptInterface
        fun abort(id: String) {
            val o = outs.remove(id) ?: return
            try { o.stream.close() } catch (_: Exception) {}
            try {
                if (o.uri != null) contentResolver.delete(o.uri, null, null)
                o.file?.delete()
            } catch (_: Exception) {
            }
        }
    }
}
