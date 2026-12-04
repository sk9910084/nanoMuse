package com.openminis.app.browser

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import com.openminis.app.logging.AppLogger
import java.net.URI

/**
 * Google sign-in / OAuth domains, and the fallback that opens them in a
 * Chrome Custom Tab.
 *
 * Google permanently disallows WebView-based sign-in in principle
 * (multi-signal detection: UA, X-Requested-With, Sec-CH-UA, JS surface,
 * TLS ClientHello), so a Google page inside a WebView can answer 403
 * disallowed_useragent. This used to route every Google auth navigation
 * out of the app's WebViews into a Custom Tab, which runs in the user's
 * real Chrome and shares its cookie jar.
 *
 * nanoMuse: sign-in stays inside the app. The person asked that a login or
 * "Sign in with Google" tap never leave nanoMuse for the phone's own
 * browser, so [shouldRouteExternally] no longer sends Google auth out:
 * the app's WebViews load those pages themselves with a plain Chrome
 * mobile agent (no `wv` token), which is what the agent browser already
 * uses. When Google still refuses a page, the in-app sign-in browser
 * (InAppOAuthActivity) shows a plain message with a one-tap "open in
 * Chrome" button; that button is the only path that still uses a Custom
 * Tab, and only when the person taps it.
 */
object GoogleAuthRouter {
    private const val TAG = "GoogleAuthRouter"

    /**
     * Domains that used to be handed off to Chrome Custom Tab. Subdomains
     * match (suffix check). Kept so callers and the in-app sign-in browser
     * can tell a Google auth page from any other page.
     */
    private val GOOGLE_AUTH_HOSTS = listOf(
        "accounts.google.com",
        "signin.google.com",
        "myaccount.google.com",
        "oauth2.googleapis.com",
        "accounts.youtube.com",
    )

    /** Returns true if [url] is on a Google sign-in / OAuth host. */
    fun isGoogleAuthUrl(url: String?): Boolean {
        if (url.isNullOrEmpty()) return false
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: return false
        return GOOGLE_AUTH_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    /**
     * Whether [url] should be opened outside the app's WebView.
     *
     * nanoMuse: always false. Google auth stays in the WebView; see the
     * class comment. The Custom Tab fallback lives in [openInCustomTab]
     * and is only used when the person taps it after Google refuses the
     * in-app page.
     */
    fun shouldRouteExternally(url: String?): Boolean {
        return false
    }

    /**
     * Launch [url] in a Chrome Custom Tab. Falls back to a plain
     * ACTION_VIEW Intent if Custom Tabs is unavailable on the device
     * (e.g. no Chrome / WebView-only ROM).
     *
     * nanoMuse: only the in-app sign-in browser's Google-blocked fallback
     * calls this, when the person taps "Open in Chrome".
     */
    fun openInCustomTab(context: Context, url: String) {
        try {
            CustomTabsIntent.Builder()
                .setShowTitle(true)
                .setUrlBarHidingEnabled(false)
                .build()
                .launchUrl(context, Uri.parse(url))
            AppLogger.info(TAG, "opened in Custom Tab: $url")
        } catch (t: Throwable) {
            AppLogger.warning(TAG, "Custom Tab launch failed, falling back to ACTION_VIEW: ${t.message}")
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
        }
    }
}
