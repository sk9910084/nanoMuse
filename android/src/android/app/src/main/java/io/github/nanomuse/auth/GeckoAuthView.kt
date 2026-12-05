package io.github.nanomuse.auth

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.openminis.app.ui.browser.BrowserExternalSchemeHandler
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebRequestError

/**
 * The sign-in browser, on Mozilla GeckoView instead of a WebView.
 *
 * Google refuses sign-in from a WebView it recognises (403
 * disallowed_useragent), and a WebView carries the recognisable `wv`
 * token even when the user agent is spoofed. GeckoView is a Firefox
 * engine, so Google sees a real Firefox and the sign-in goes through
 * without a Chrome spoof. The rest of the flow is the same as the
 * WebView version: the provider redirects to the app's loopback
 * callback, the waiting OAuthCallbackServer captures the code, and the
 * host activity closes itself.
 *
 * The Gecko runtime is a process-level singleton: creating one is
 * expensive, and it owns the cookie store, so it lives for the life of
 * the process and is never shut down here. A Gecko session is cheap
 * and is created per sign-in and closed when this view leaves
 * composition.
 *
 * One GeckoView limit to know about: GeckoView does not surface HTTP
 * status codes, so a literal 403 cannot be detected the way the
 * WebView version did (onReceivedHttpError). The "Google will not sign
 * in here" banner now fires when a Google sign-in page fails to load
 * at the network level; it stays as a safety net, and the Firefox
 * engine is what keeps the 403 from happening.
 */
private object GeckoAuthRuntime {
    @Volatile
    private var runtime: GeckoRuntime? = null

    fun get(context: Context): GeckoRuntime {
        return runtime ?: synchronized(this) {
            runtime ?: GeckoRuntime.create(context.applicationContext).also { runtime = it }
        }
    }
}

/**
 * Controls one sign-in session. Created by the host activity and handed
 * to [GeckoAuthView]; the view fills in the session and the navigation
 * delegate keeps the back and forward state current.
 */
class GeckoAuthController {
    internal var session: GeckoSession? = null
    internal var currentUrl: String = ""

    private var canGoBackValue: Boolean = false
    private var canGoForwardValue: Boolean = false

    /** True when the session can go back a page. Updated by the navigation delegate. */
    val canGoBack: Boolean get() = canGoBackValue

    /** True when the session can go forward a page. Updated by the navigation delegate. */
    val canGoForward: Boolean get() = canGoForwardValue

    internal fun setCanGoBack(value: Boolean) {
        canGoBackValue = value
    }

    internal fun setCanGoForward(value: Boolean) {
        canGoForwardValue = value
    }

    /** Go back a page when the session can. Does nothing otherwise. */
    fun goBack() {
        if (canGoBackValue) session?.goBack()
    }

    /** Go forward a page when the session can. Does nothing otherwise. */
    fun goForward() {
        if (canGoForwardValue) session?.goForward()
    }

    /** Close the session. Safe to call more than once. */
    fun close() {
        session?.close()
        session = null
        currentUrl = ""
        canGoBackValue = false
        canGoForwardValue = false
    }
}

/**
 * A GeckoView sign-in page inside Compose.
 *
 * @param url the authorization URL to load first.
 * @param redirectUri the loopback redirect the caller is waiting for.
 * @param controller the session controller, created by the host.
 * @param onUrlChange called when the page URL changes.
 * @param onLoopbackRedirect called when the page reaches the loopback redirect.
 * @param onLoadingChange called when page loading starts and stops.
 * @param onCanGoBackChange called when back navigation becomes possible or impossible.
 * @param onGoogleBlocked called when a Google sign-in page fails to load, so the host can offer the Chrome fallback.
 */
@Composable
fun GeckoAuthView(
    url: String,
    redirectUri: String,
    controller: GeckoAuthController,
    modifier: Modifier = Modifier,
    onUrlChange: (String) -> Unit,
    onLoopbackRedirect: (String) -> Unit,
    onLoadingChange: (Boolean) -> Unit,
    onCanGoBackChange: (Boolean) -> Unit = { },
    onGoogleBlocked: () -> Unit,
) {
    val currentOnUrlChange by rememberUpdatedState(onUrlChange)
    val currentOnLoopbackRedirect by rememberUpdatedState(onLoopbackRedirect)
    val currentOnLoadingChange by rememberUpdatedState(onLoadingChange)
    val currentOnCanGoBackChange by rememberUpdatedState(onCanGoBackChange)
    val currentOnGoogleBlocked by rememberUpdatedState(onGoogleBlocked)
    val currentRedirectUri by rememberUpdatedState(redirectUri)

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { context ->
            val runtime = GeckoAuthRuntime.get(context)
            val session = GeckoSession()
            session.navigationDelegate = object : GeckoSession.NavigationDelegate {
                override fun onLocationChange(
                    session: GeckoSession,
                    url: String?,
                    perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
                    hasUserGesture: Boolean,
                ) {
                    if (url.isNullOrBlank()) return
                    controller.currentUrl = url
                    currentOnUrlChange(url)
                    // The callback server has the code by now: it answers
                    // the request before this navigation commits.
                    if (InAppAuthWebView.isLoopbackRedirect(url, currentRedirectUri)) {
                        currentOnLoopbackRedirect(url)
                    }
                }

                override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                    controller.setCanGoBack(canGoBack)
                    currentOnCanGoBackChange(canGoBack)
                }

                override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                    controller.setCanGoForward(canGoForward)
                }

                // nanoMuse: GeckoView 145 declares onLoadRequest as
                // GeckoResult<AllowOrDeny>?, not GeckoResult<Boolean>?
                // (the 161 API the first draft used). allow() and deny()
                // already return GeckoResult<AllowOrDeny>.
                override fun onLoadRequest(
                    session: GeckoSession,
                    request: GeckoSession.NavigationDelegate.LoadRequest,
                ): GeckoResult<AllowOrDeny>? {
                    val uri = request.uri
                    // The loopback redirect is the finish line. Let the
                    // session load it so the waiting callback server
                    // receives the code.
                    if (InAppAuthWebView.isLoopbackRedirect(uri, currentRedirectUri)) {
                        return GeckoResult.allow()
                    }
                    // tel:, mailto:, intent:// and friends go to the
                    // matching app; http(s) loads in the session.
                    return if (BrowserExternalSchemeHandler.handle(
                            context,
                            uri,
                            BrowserExternalSchemeHandler.Origin.USER_INITIATED,
                        )
                    ) {
                        GeckoResult.deny()
                    } else {
                        GeckoResult.allow()
                    }
                }

                override fun onNewSession(
                    session: GeckoSession,
                    uri: String,
                ): GeckoResult<GeckoSession>? {
                    // A link that opens a new window loads in this same
                    // session, so the sign-in stays in this one view.
                    return GeckoResult.fromValue(session)
                }

                override fun onLoadError(
                    session: GeckoSession,
                    uri: String?,
                    error: WebRequestError,
                ): GeckoResult<String>? {
                    // The loopback callback itself errored (the callback
                    // server is gone, or the port closed). The provider
                    // already sent the person back, so close; the waiting
                    // manager reports the failure.
                    if (InAppAuthWebView.isLoopbackRedirect(uri, currentRedirectUri)) {
                        uri?.let { currentOnLoopbackRedirect(it) }
                    } else if (InAppAuthWebView.isGoogleAuthUrl(uri)) {
                        // GeckoView does not report HTTP status codes, so
                        // a network failure on a Google sign-in page is the
                        // trigger for the Chrome fallback banner.
                        currentOnGoogleBlocked()
                    }
                    return null
                }
            }
            session.progressDelegate = object : GeckoSession.ProgressDelegate {
                override fun onPageStart(session: GeckoSession, url: String) {
                    controller.currentUrl = url
                    currentOnLoadingChange(true)
                    currentOnUrlChange(url)
                }

                override fun onPageStop(session: GeckoSession, success: Boolean) {
                    currentOnLoadingChange(false)
                    // The provider sent the person back to the app's
                    // loopback callback. The callback server has the code
                    // by now (it answers the request before this page
                    // finishes), so close.
                    if (InAppAuthWebView.isLoopbackRedirect(controller.currentUrl, currentRedirectUri)) {
                        currentOnLoopbackRedirect(controller.currentUrl)
                    }
                }

                override fun onProgressChange(session: GeckoSession, progress: Int) {
                    // The host shows a binary loading bar; fine progress is not needed.
                }
            }
            session.open(runtime)
            controller.session = session
            GeckoView(context).apply {
                setSession(session)
                session.loadUri(url)
            }
        },
        onRelease = {
            controller.close()
        },
    )
}
