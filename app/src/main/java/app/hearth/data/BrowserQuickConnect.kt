package app.hearth.data

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * QuickConnect's relay, the way a browser reaches it: Synology's own page at
 * quickconnect.to/<ID> works out how to reach the NAS (directly or through a
 * relay server) and then goes there. This opens that page in an invisible
 * WebView and reports the address it goes to; nothing is shown or kept.
 */
class BrowserQuickConnect(private val context: Context) {
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun resolve(portalUrl: String): String? = withContext(Dispatchers.Main) {
        val id = Uri.parse(portalUrl).lastPathSegment.orEmpty().lowercase()
        suspendCancellableCoroutine { cont ->
            val web = WebView(context.applicationContext)
            fun finish(url: String?) {
                if (!cont.isActive) return
                cont.resume(url)
                web.post { web.stopLoading(); web.destroy() }
            }
            web.settings.javaScriptEnabled = true // the page finds the NAS with JavaScript
            web.settings.domStorageEnabled = true
            web.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (arrived(url, id)) { finish(url); return true }
                    return false
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    if (url != null && arrived(url, id)) finish(url)
                }
            }
            cont.invokeOnCancellation { web.post { web.stopLoading(); web.destroy() } }
            web.loadUrl(portalUrl)
        }
    }

    companion object {
        /** Whether the page has moved on from QuickConnect's own site to the NAS. */
        internal fun arrived(url: String, id: String): Boolean {
            val host = Uri.parse(url).host?.lowercase() ?: return false
            val synology = host == "quickconnect.to" || host.endsWith(".quickconnect.to") || host == "quickconnect.cn" || host.endsWith(".quickconnect.cn")
            if (!synology) return true // a home address, or the NAS's own name
            return id.isNotEmpty() && (host.startsWith("$id.") || host.contains(".$id."))
        }
    }
}
