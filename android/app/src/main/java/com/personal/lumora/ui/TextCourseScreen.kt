package com.personal.lumora.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import com.personal.lumora.data.Store
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Asks the page for its progress. Pages that listen for the "claude:export" event answer with one row
 * per lesson ({ Completed: "yes" | "no", ... }); other pages report nothing. Same script as the desktop app.
 */
private const val PROGRESS_JS = """(() => {
  let rows = null;
  try { dispatchEvent(new CustomEvent('claude:export', { detail: { setRows: (_s, r) => { rows = r; } } })); } catch (e) {}
  if (!Array.isArray(rows) || !rows.length) return null;
  const done = rows.filter(r => /^(yes|true|done|completed)$/i.test(String((r && (r.Completed ?? r.completed)) ?? ''))).length;
  return { done, total: rows.length };
})()"""

private fun parseProgress(result: String?): Pair<Int, Int>? = runCatching {
    val o = Json.parseToJsonElement(result ?: return null).jsonObject
    o.getValue("done").jsonPrimitive.int to o.getValue("total").jsonPrimitive.int
}.getOrNull()

/** Shows a text course: the folder's HTML course page, in a WebView. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TextCourseScreen(root: String, page: File, onBack: () -> Unit) {
    var web by remember { mutableStateOf<WebView?>(null) }
    val pageUrl = remember(page) { Uri.fromFile(page) }

    fun saveProgress(view: WebView, then: () -> Unit = {}) {
        view.evaluateJavascript(PROGRESS_JS) { r ->
            parseProgress(r)?.let { (done, total) -> Store.setTextProgress(root, done, total) }
            then()
        }
    }

    // Save progress, then leave.
    BackHandler { web?.let { saveProgress(it, onBack) } ?: onBack() }

    Box(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(android.graphics.Color.BLACK)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true      // the page saves its progress in localStorage
                    settings.allowFileAccess = true        // load the page from device storage
                    settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val url = request.url
                            if (url.scheme == "file" && url.path == pageUrl.path) return false   // same page (lesson links)
                            if (url.scheme == "http" || url.scheme == "https") {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, url)) }
                            }
                            return true
                        }

                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = saveProgress(view)
                        override fun onPageFinished(view: WebView, url: String?) = saveProgress(view)
                    }
                    loadUrl(pageUrl.toString())
                    web = this
                }
            },
            onRelease = { it.destroy() },
        )
    }
}
