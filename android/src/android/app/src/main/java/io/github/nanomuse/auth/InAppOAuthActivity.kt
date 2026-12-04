package io.github.nanomuse.auth

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.openminis.app.R
import com.openminis.app.browser.GoogleAuthRouter
import com.openminis.app.ui.browser.BrowserExternalSchemeHandler
import com.openminis.app.ui.theme.MinisTheme

/**
 * The sign-in browser. Hosts one WebView for a login / OAuth authorization
 * page and stays inside nanoMuse: the person signs in here, the provider
 * redirects to the app's loopback callback, the waiting
 * [com.openminis.app.auth.OAuthCallbackServer] captures the code, and this
 * activity closes itself. Nothing leaves the app for the phone's own
 * browser.
 *
 * Started by [com.openminis.app.auth.OAuthManager.startLogin] (provider
 * sign-in: Claude, OpenAI, xAI, Kimi, Gemini, Antigravity) and by
 * [com.openminis.app.mcp.oauth.MCPOAuthController.authorize] (MCP OAuth,
 * including Composio). The caller passes the authorization URL and the
 * loopback redirect URI it is waiting for.
 *
 * Google can still refuse a page inside a WebView (403
 * disallowed_useragent). When that happens this shows a plain message with
 * a one-tap "open in Chrome" button, so the sign-in is not a dead end: the
 * fallback is the person's choice, not an automatic redirect.
 */
class InAppOAuthActivity : ComponentActivity() {

    companion object {
        const val EXTRA_URL = "io.github.nanomuse.auth.EXTRA_URL"
        const val EXTRA_REDIRECT_URI = "io.github.nanomuse.auth.EXTRA_REDIRECT_URI"
        const val EXTRA_TITLE = "io.github.nanomuse.auth.EXTRA_TITLE"

        /** Open [url] for sign-in, watching for a redirect to [redirectUri]. */
        fun start(context: Context, url: String, redirectUri: String, title: String? = null) {
            val intent = Intent(context, InAppOAuthActivity::class.java).apply {
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_REDIRECT_URI, redirectUri)
                title?.let { putExtra(EXTRA_TITLE, it) }
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    private var webViewRef: WebView? = null
    private var authUrl: String = ""
    private var redirectUri: String = ""
    private var finished = false

    private var isLoading by mutableStateOf(true)
    private var currentUrl by mutableStateOf("")
    private var googleBlocked by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        authUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        redirectUri = intent.getStringExtra(EXTRA_REDIRECT_URI).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE)
            ?: getString(R.string.nm_inapp_oauth_title)
        if (authUrl.isBlank()) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val webView = webViewRef
                if (webView != null && webView.canGoBack()) {
                    webView.goBack()
                } else {
                    finishWith(Activity.RESULT_CANCELED)
                }
            }
        })

        setContent {
            MinisTheme {
                InAppOAuthScreen(
                    title = title,
                    isLoading = isLoading,
                    googleBlocked = googleBlocked,
                    onClose = { finishWith(Activity.RESULT_CANCELED) },
                    onOpenInChrome = {
                        val url = currentUrl.ifBlank { authUrl }
                        GoogleAuthRouter.openInCustomTab(this, url)
                        finishWith(Activity.RESULT_CANCELED)
                    },
                    onDismissBlocked = { googleBlocked = false },
                    onWebViewCreated = { webView -> webViewRef = webView },
                    onLoad = { url -> currentUrl = url },
                )
            }
        }
    }

    override fun onDestroy() {
        webViewRef?.apply {
            stopLoading()
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
        webViewRef = null
        super.onDestroy()
    }

    /** Finish once, persisting the sign-in cookies first. */
    private fun finishWith(resultCode: Int) {
        if (finished) return
        finished = true
        InAppAuthWebView.flushCookies()
        setResult(resultCode)
        finish()
    }

    /** The WebView client: watches for the loopback redirect and for Google refusing the page. */
    private inner class AuthWebViewClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url?.toString() ?: return true
            // The loopback redirect is the finish line. Let the WebView load
            // it so the waiting callback server receives the code; the
            // activity closes in onPageFinished.
            if (InAppAuthWebView.isLoopbackRedirect(url, redirectUri)) return false
            val scheme = request.url?.scheme?.lowercase()
            if (scheme == "http" || scheme == "https") return false
            // tel:, mailto:, intent:// and friends go to the matching app.
            return BrowserExternalSchemeHandler.handle(
                view.context,
                request.url,
                BrowserExternalSchemeHandler.Origin.USER_INITIATED,
            )
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            isLoading = true
            if (!url.isNullOrBlank()) currentUrl = url
        }

        override fun onPageFinished(view: WebView, url: String?) {
            isLoading = false
            if (!url.isNullOrBlank()) currentUrl = url
            // The provider sent the person back to the app's loopback
            // callback. The callback server has the code by now (it answers
            // the request before this page finishes), so close.
            if (InAppAuthWebView.isLoopbackRedirect(url, redirectUri)) {
                finishWith(Activity.RESULT_OK)
            }
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse,
        ) {
            // Google refusing a sign-in page inside a WebView (403). Only the
            // main frame counts; a blocked subresource is not the sign-in.
            if (request.isForMainFrame && errorResponse.statusCode == 403 &&
                InAppAuthWebView.isGoogleAuthUrl(request.url?.toString())
            ) {
                googleBlocked = true
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            if (!request.isForMainFrame) return
            // The loopback callback itself errored (the callback server is
            // gone, or the port closed). The provider already sent the person
            // back, so close; the waiting manager reports the failure.
            if (InAppAuthWebView.isLoopbackRedirect(request.url?.toString(), redirectUri)) {
                finishWith(Activity.RESULT_OK)
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun InAppOAuthScreen(
        title: String,
        isLoading: Boolean,
        googleBlocked: Boolean,
        onClose: () -> Unit,
        onOpenInChrome: () -> Unit,
        onDismissBlocked: () -> Unit,
        onWebViewCreated: (WebView) -> Unit,
        onLoad: (String) -> Unit,
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.nm_inapp_oauth_close))
                        }
                    },
                )
            },
        ) { padding ->
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                if (isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { context ->
                            WebView(context).apply {
                                InAppAuthWebView.configure(this)
                                webViewClient = AuthWebViewClient()
                                onWebViewCreated(this)
                                loadUrl(authUrl)
                                onLoad(authUrl)
                            }
                        },
                    )
                }
                if (googleBlocked) {
                    Card(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = stringResource(R.string.nm_inapp_oauth_google_blocked_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.nm_inapp_oauth_google_blocked_body),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(onClick = onOpenInChrome, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.nm_inapp_oauth_open_in_chrome))
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(onClick = onDismissBlocked, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.nm_inapp_oauth_stay_here))
                            }
                        }
                    }
                }
            }
        }
    }
}
