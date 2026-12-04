package io.github.nanomuse.auth

import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import java.net.URI

/**
 * The sign-in browser that stays inside the app. A login or a "Sign in with
 * Google" tap used to leave nanoMuse for the phone's own Chrome (an
 * ACTION_VIEW intent for provider OAuth, a Chrome Custom Tab for Google
 * auth domains), and the person had to come back by hand. This configures a
 * WebView so the whole sign-in happens in the app instead.
 *
 * Google refuses sign-in from a WebView it recognises (403
 * disallowed_useragent). The recognisable part is the user agent: the stock
 * WebView agent carries a `wv` token. This sets a plain Chrome mobile agent
 * with no `wv`, which is what the agent browser already uses. Google also
 * reads other signals, so a Google page can still answer 403; the activity
 * that hosts this WebView shows a plain message and a one-tap "open in
 * Chrome" fallback for that case, instead of leaving the person stuck.
 */
object InAppAuthWebView {
    /** Chrome on a Pixel 8. No `wv` token, so Google's user-agent check passes. */
    const val CHROME_MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

    /**
     * Google sign-in / OAuth hosts. The same set GoogleAuthRouter routes out
     * to a Custom Tab; this WebView keeps them in the app instead.
     */
    private val GOOGLE_AUTH_HOSTS = listOf(
        "accounts.google.com",
        "signin.google.com",
        "myaccount.google.com",
        "oauth2.googleapis.com",
        "accounts.youtube.com",
    )

    /** True when [url] is on a Google sign-in / OAuth host. */
    fun isGoogleAuthUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: return false
        return GOOGLE_AUTH_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    /**
     * True when [url] is the OAuth loopback redirect the caller is waiting
     * for ([redirectUri], e.g. `http://localhost:54545/callback`). Matches
     * by host and port and path prefix, so a provider that appends extra
     * query parameters still counts.
     */
    fun isLoopbackRedirect(url: String?, redirectUri: String?): Boolean {
        if (url.isNullOrBlank() || redirectUri.isNullOrBlank()) return false
        val got = runCatching { URI(url) }.getOrNull() ?: return false
        val want = runCatching { URI(redirectUri) }.getOrNull() ?: return false
        val gotHost = got.host?.lowercase() ?: return false
        if (gotHost != "localhost" && gotHost != "127.0.0.1") return false
        val wantHost = want.host?.lowercase() ?: return false
        if (wantHost != "localhost" && wantHost != "127.0.0.1") return false
        if (got.port != want.port) return false
        val gotPath = got.path ?: ""
        val wantPath = want.path ?: ""
        return gotPath == wantPath || gotPath.startsWith("$wantPath/")
    }

    /** Settings for a sign-in WebView: Chrome agent, scripting, storage, cookies. */
    fun configure(webView: WebView) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = false
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            userAgentString = CHROME_MOBILE_UA
        }
        // Sign-in pages set cookies across origins (Google, the provider,
        // the OAuth dance). First- and third-party cookies both on, matching
        // the agent browser, so a login that works in Chrome works here.
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
    }

    /** Persist the sign-in cookies so the next sign-in in this WebView keeps the session. */
    fun flushCookies() {
        runCatching { CookieManager.getInstance().flush() }
    }
}
