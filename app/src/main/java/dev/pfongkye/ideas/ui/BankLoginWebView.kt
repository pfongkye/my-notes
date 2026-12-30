package dev.pfongkye.ideas.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import dev.pfongkye.ideas.expenses.bank.BankRedirect

/**
 * The bank login page, so the strong authentication runs inside the app. JavaScript is needed by bank pages. The callback
 * address (`https://localhost/callback`) leads nowhere on a phone, so the navigation to it is stopped here and handed to
 * [onCallback], and is never loaded. Pages other than https are not opened (a bank app link cannot be followed from a
 * WebView, see docs/bank-sync.md). Cookies, storage and the cache are wiped when the page closes, so no bank session
 * stays in the app.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BankLoginWebView(url: String, onCallback: (String) -> Unit, onCrashed: () -> Unit, modifier: Modifier = Modifier) {
    val latest = remember { arrayOf(onCallback) }
    latest[0] = onCallback
    val crashed = remember { arrayOf(onCrashed) }
    crashed[0] = onCrashed
    val holder = remember { arrayOfNulls<WebView>(1) }
    DisposableEffect(Unit) {
        onDispose {
            holder[0]?.let { view ->
                view.stopLoading()
                view.clearCache(true)
                view.clearHistory()
                view.clearFormData()
                view.destroy()
            }
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
        }
    }
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                holder[0] = this
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                with(settings) {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    safeBrowsingEnabled = true
                    setGeolocationEnabled(false)
                    setSupportMultipleWindows(false)
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val target = request.url.toString()
                        if (BankRedirect.isCallback(target)) {
                            latest[0](target)
                            return true
                        }
                        return request.url.scheme != "https"
                    }

                    // The renderer died (memory): drop this page instead of taking the whole app down with it.
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                        crashed[0]()
                        return true
                    }
                }
                loadUrl(url)
            }
        },
    )
}
