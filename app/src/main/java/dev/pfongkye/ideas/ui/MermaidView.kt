package dev.pfongkye.ideas.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader

/**
 * Renders Mermaid [code] with the mermaid.js bundled in the app assets. The WebView is locked down:
 * it has no JavaScript bridge, serves only the bundled assets through [WebViewAssetLoader], and
 * answers every other request with an empty 403, so nothing leaves the device.
 *
 * [onResult] receives true when the diagram rendered and false on a parse or render error.
 * With [zoomable] the page can be pinch-zoomed and panned (full-screen viewer).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun MermaidView(
    code: String,
    modifier: Modifier = Modifier,
    zoomable: Boolean = false,
    onResult: (Boolean) -> Unit = {},
) {
    val onResultState = remember { arrayOf(onResult) }
    onResultState[0] = onResult
    AndroidView(
        modifier = modifier,
        factory = { context ->
            val loader = WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
                .build()
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setBackgroundColor(android.graphics.Color.WHITE)
                with(settings) {
                    javaScriptEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    blockNetworkLoads = true
                    safeBrowsingEnabled = true
                    domStorageEnabled = false
                    setGeolocationEnabled(false)
                    setSupportMultipleWindows(false)
                    setSupportZoom(zoomable)
                    builtInZoomControls = zoomable
                    displayZoomControls = false
                    useWideViewPort = true
                    loadWithOverviewMode = true
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                        loader.shouldInterceptRequest(request.url) ?: WebResourceResponse(
                            "text/plain", "utf-8", 403, "Blocked", emptyMap(), "".byteInputStream(),
                        )

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

                    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = Unit

                    override fun onPageFinished(view: WebView, url: String?) {
                        view.evaluateJavascript(MermaidScript.renderCall(view.tag as String), null)
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onReceivedTitle(view: WebView, title: String?) {
                        when (title) {
                            MermaidScript.TITLE_OK -> onResultState[0](true)
                            MermaidScript.TITLE_ERROR -> onResultState[0](false)
                        }
                    }
                }
                tag = code
                loadUrl(MermaidScript.PAGE_URL)
            }
        },
        update = { view ->
            if (view.tag != code) {
                view.tag = code
                view.evaluateJavascript(MermaidScript.renderCall(code), null)
            }
        },
        onRelease = { it.destroy() },
    )
}
