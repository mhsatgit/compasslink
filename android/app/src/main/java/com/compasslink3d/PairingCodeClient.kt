package com.compasslink3d

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Runs the bundled OPAQUE implementation in an isolated, local-only WebView. */
internal class PairingCodeClient(context: Context) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var closed = false
    private var view: WebView? = null

    init {
        main.post {
            if (closed) return@post
            view = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                        val url = request.url
                        val mime = when (url.path) {
                            "/index.html" -> "text/html"
                            "/client.mjs", "/opaque.mjs" -> "text/javascript"
                            else -> null
                        }
                        return if (url.scheme == "https" && url.authority == HOST && mime != null)
                            WebResourceResponse(mime, "UTF-8", context.assets.open("pairing${url.path}"))
                        else WebResourceResponse("text/plain", "UTF-8", 404, "Not found", emptyMap(),
                            ByteArrayInputStream(byteArrayOf()))
                    }
                }
                loadUrl("https://$HOST/index.html")
            }
        }
    }

    fun exchange(password: String, response: String = "", state: String = "", fingerprint: String = ""): JSONObject {
        val result = ArrayBlockingQueue<String>(1)
        val args = JSONArray(listOf(password, response, state, fingerprint))
        var submitted = false
        fun poll() {
            if (closed) return
            val web = view ?: return
            val script = if (submitted) "window.pairingCodeResult || null"
                else "typeof window.beginPairingCode === 'function' && window.beginPairingCode(...$args)"
            web.evaluateJavascript(script) { value ->
                if (closed) return@evaluateJavascript
                if (submitted && value.startsWith("{")) result.offer(value)
                else {
                    if (value == "true") submitted = true
                    main.postDelayed(::poll, 32)
                }
            }
        }
        main.post(::poll)
        val message = result.poll(10, TimeUnit.SECONDS)
            ?: throw LinkException("The phone could not start secure code pairing. Try scanning the QR code.")
        return JSONObject(message).also {
            if (it.optBoolean("error")) throw LinkException("Could not verify the pairing code.")
        }
    }

    override fun close() {
        closed = true
        main.post {
            view?.destroy()
            view = null
        }
    }

    private companion object {
        const val HOST = "compasslink-pairing.invalid"
    }
}
