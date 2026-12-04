package io.github.nanomuse.browser

import android.content.Context
import android.content.MutableContextWrapper
import android.webkit.WebView

/**
 * The soft keyboard on the browser takeover.
 *
 * The agent browser's WebViews are created with the application context (the
 * tab pool lives in the app, not in one screen), and a WebView made that way
 * cannot show the soft keyboard: the input method needs an activity window,
 * and the application context has none. So when the agent hands its tab to
 * the person (BrowserHandOver: login, verification code, payment, CAPTCHA)
 * and they tap a text field in the browser sheet, no keyboard appears and
 * they cannot type.
 *
 * The fix is a [MutableContextWrapper]: the WebView is created with a
 * wrapper around the application context, and when the sheet mounts the
 * WebView ([com.openminis.app.ui.browser.BrowserWebView]) the wrapper's base
 * context is swapped to the activity hosting the sheet, so the keyboard,
 * file chooser and dialogs work. When the sheet releases the WebView the
 * base context goes back to the application context, so the long-lived tab
 * does not hold the activity and leak it.
 */
object BrowserKeyboard {

    /** Wrap [context] so the WebView's base context can be swapped later. */
    fun wrapContext(context: Context): MutableContextWrapper =
        MutableContextWrapper(context)

    /**
     * Point the WebView at the activity that is showing it, so the soft
     * keyboard (and file chooser, dialogs) work. No-op when the WebView was
     * not created with [wrapContext].
     */
    fun attachToActivity(webView: WebView, activityContext: Context) {
        val wrapper = webView.context as? MutableContextWrapper ?: return
        // Only swap when the activity is actually different; re-mounting the
        // same sheet must not churn the WebView's context.
        if (wrapper.baseContext !== activityContext) {
            wrapper.baseContext = activityContext
        }
    }

    /**
     * Point the WebView back at the application context, so the long-lived
     * tab does not hold the activity. No-op when the WebView was not created
     * with [wrapContext].
     */
    fun detachToApplication(webView: WebView) {
        val wrapper = webView.context as? MutableContextWrapper ?: return
        val appContext = wrapper.baseContext.applicationContext ?: return
        if (wrapper.baseContext !== appContext) {
            wrapper.baseContext = appContext
        }
    }
}
