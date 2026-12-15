package eu.kanade.tachiyomi.ui.komora.atoon

import android.app.Application
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONTokener
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.coroutines.resume

internal object AtoonWebCatalogue {
    data class Result(val html: String, val url: String)

    suspend fun load(url: String, detail: Boolean = false): Result = withContext(Dispatchers.Main) {
        val expected = checkNotNull(url.toHttpUrlOrNull())
        val webView = WebView(Injekt.get<Application>())
        AtoonPerformance.viewOpened()
        try {
            webView.settings.javaScriptEnabled = true
            webView.settings.domStorageEnabled = true
            webView.settings.allowFileAccess = false
            webView.settings.allowContentAccess = false
            webView.settings.javaScriptCanOpenWindowsAutomatically = false
            var mainError: String? = null
            webView.webViewClient = object : WebViewClient() {
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) {
                        mainError = "${error.errorCode}: ${error.description}"
                        AtoonDiagnostics.add("WebView main error: $mainError")
                    }
                }

                override fun onPageFinished(view: WebView, url: String) {
                    AtoonDiagnostics.add("WebView page finished: $url")
                }
            }
            AtoonDiagnostics.add("WebView load: $url; JavaScript enabled")
            webView.loadUrl(url)
            withTimeout(30000L) {
                var lastCount = -1
                var stable = 0
                while (true) {
                    delay(500)
                    check(mainError == null) { "WebView load failed: $mainError" }
                    val current = webView.url?.toHttpUrlOrNull()
                    if (current == null || current.scheme != expected.scheme ||
                        current.host != expected.host || current.port != expected.port) continue
                    val selector = if (detail) ".gallery-preview .thumbnail-list a[href]" else ".gallery-content h1 a[href]"
                    val count = evaluate(webView, "document.querySelectorAll('$selector').length").toIntOrNull() ?: 0
                    if (count != lastCount) {
                        AtoonDiagnostics.add("WebView rendered candidates: $count")
                        lastCount = count
                        stable = 0
                    } else {
                        stable++
                    }
                    if (count > 0 && stable >= 2) {
                        val raw = evaluate(webView, """
                            (() => {
                                const images = document.querySelectorAll(".gallery-content .dj-img1 img, .gallery-preview img, #bigtn_img");
                                images.forEach(img => {
                                    if (img.currentSrc && img.complete && img.naturalWidth > 0) {
                                        img.setAttribute("data-komora-current-src", img.currentSrc);
                                    }
                                });
                                return document.documentElement.outerHTML;
                            })()
                        """.trimIndent())
                        val html = JSONTokener(raw).nextValue() as? String ?: error("WebView HTML unavailable")
                        val finalUrl = webView.url ?: url
                        val finalOrigin = checkNotNull(finalUrl.toHttpUrlOrNull())
                        check(finalOrigin.scheme == expected.scheme && finalOrigin.host == expected.host && finalOrigin.port == expected.port)
                        AtoonDiagnostics.add("WebView HTML chars: ${html.length}; final URL: $finalUrl")
                        return@withTimeout Result(html, finalUrl)
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                error("WebView catalogue unavailable")
            }
        } finally {
            webView.stopLoading()
            try { webView.destroy() } finally { AtoonPerformance.viewClosed() }
        }
    }

    private suspend fun evaluate(webView: WebView, script: String): String =
        suspendCancellableCoroutine { continuation ->
            webView.evaluateJavascript(script) { value ->
                if (continuation.isActive) continuation.resume(value ?: "null")
            }
        }
}
