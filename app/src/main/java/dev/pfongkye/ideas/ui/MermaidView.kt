package dev.pfongkye.ideas.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader

private const val RENDER_TIMEOUT_MS = 15_000L

/** Per-WebView render state: the code on screen, whether the page is ready, and the pending timeout. */
private class RenderState(var code: String) {
    var pageReady = false
    var timeout: Runnable? = null
}

private fun WebView.render(state: RenderState, report: (Boolean) -> Unit) {
    state.timeout?.let { removeCallbacks(it) }
    val timeout = Runnable { report(false) }
    state.timeout = timeout
    postDelayed(timeout, RENDER_TIMEOUT_MS)
    evaluateJavascript(MermaidScript.renderCall(state.code), null)
}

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
                .addPathHandler("/assets/", MermaidAssets(WebViewAssetLoader.AssetsPathHandler(context)))
                .build()
            val state = RenderState(code)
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
                        state.pageReady = true
                        view.render(state) { onResultState[0](it) }
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) {
                            state.timeout?.let { view.removeCallbacks(it) }
                            onResultState[0](false)
                        }
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onReceivedTitle(view: WebView, title: String?) {
                        if (title == MermaidScript.TITLE_OK || title == MermaidScript.TITLE_ERROR) {
                            state.timeout?.let { view.removeCallbacks(it) }
                            onResultState[0](title == MermaidScript.TITLE_OK)
                        }
                    }
                }
                tag = state
                loadUrl(MermaidScript.PAGE_URL)
            }
        },
        update = { view ->
            val state = view.tag as RenderState
            if (state.code != code) {
                state.code = code
                // Before the page has loaded, onPageFinished renders the latest code.
                if (state.pageReady) view.render(state) { onResultState[0](it) }
            }
        },
        onRelease = {
            (it.tag as? RenderState)?.timeout?.let { t -> it.removeCallbacks(t) }
            it.destroy()
        },
    )
}

/** Serves only `assets/mermaid/`, so the page cannot read other bundled assets. */
private class MermaidAssets(private val assets: WebViewAssetLoader.PathHandler) : WebViewAssetLoader.PathHandler {
    override fun handle(path: String): WebResourceResponse? =
        if (path.startsWith("mermaid/") && !path.contains("..")) assets.handle(path) else null
}
