package app.hearth.data

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import app.hearth.data.remote.QuickConnect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import kotlin.coroutines.resume

/**
 * QuickConnect's relay, the way a browser reaches it: Synology's own page at
 * quickconnect.to/<ID> works out how to reach the NAS (directly or through a
 * relay server, <ID>.<relay>.quickconnect.to) and then goes there. This opens
 * that page in an invisible WebView and reports the address it goes to.
 *
 * The page may leave cookies for the relay behind; they stay in the WebView's
 * cookie store, where [WebViewCookies] hands them to Hearth's own requests.
 */
class BrowserQuickConnect(private val context: Context) {
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun resolve(portalUrl: String): String? = withContext(Dispatchers.Main) {
        val id = Uri.parse(portalUrl).lastPathSegment.orEmpty().lowercase()
        suspendCancellableCoroutine { cont ->
            val web = WebView(context.applicationContext)
            var lastSeen: String? = null
            fun finish(url: String?) {
                if (!cont.isActive) return
                CookieManager.getInstance().flush()
                cont.resume(url)
                web.post { web.stopLoading(); web.destroy() }
            }
            fun seen(url: String?): Boolean {
                if (url == null) return false
                val host = Uri.parse(url).host ?: return false
                if (QuickConnect.ownHost(host, id)) lastSeen = url
                if (QuickConnect.arrived(host, id)) { finish(url); return true }
                return false
            }
            web.settings.javaScriptEnabled = true // the page finds the NAS with JavaScript
            web.settings.domStorageEnabled = true
            web.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    seen(request.url.toString())

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) { seen(url) }
            }
            // Some relays stay on <ID>.quickconnect.to itself and work by cookie: if the
            // page goes nowhere else, that address is the answer.
            web.postDelayed({ finish(lastSeen) }, 20_000)
            cont.invokeOnCancellation { web.post { web.stopLoading(); web.destroy() } }
            web.loadUrl(portalUrl)
        }
    }
}

/**
 * Lets Hearth's requests to QuickConnect's relay carry the cookies Synology's
 * page set in the WebView (some relays only pass on requests that have them).
 * Only QuickConnect's own hosts: nothing else is shared between the two.
 */
class WebViewCookies : CookieJar {
    private fun relay(url: HttpUrl) = QuickConnect.isSynologyHost(url.host)

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (!relay(url)) return emptyList()
        val header = runCatching { CookieManager.getInstance().getCookie(url.toString()) }.getOrNull() ?: return emptyList()
        return header.split(';').mapNotNull { Cookie.parse(url, it.trim()) }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!relay(url)) return
        runCatching {
            val m = CookieManager.getInstance()
            cookies.forEach { m.setCookie(url.toString(), it.toString()) }
        }
    }
}
