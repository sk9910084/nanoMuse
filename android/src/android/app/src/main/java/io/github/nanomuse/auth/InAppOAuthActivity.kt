package io.github.nanomuse.auth

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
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
import com.openminis.app.R
import com.openminis.app.browser.GoogleAuthRouter
import com.openminis.app.ui.theme.MinisTheme

/**
 * The sign-in browser. Hosts one GeckoView for a login / OAuth
 * authorization page and stays inside nanoMuse: the person signs in
 * here, the provider redirects to the app's loopback callback, the
 * waiting [com.openminis.app.auth.OAuthCallbackServer] captures the
 * code, and this activity closes itself. Nothing leaves the app for
 * the phone's own browser.
 *
 * Started by [com.openminis.app.auth.OAuthManager.startLogin] (provider
 * sign-in: Claude, OpenAI, xAI, Kimi, Gemini, Antigravity) and by
 * [com.openminis.app.mcp.oauth.MCPOAuthController.authorize] (MCP OAuth,
 * including Composio). The caller passes the authorization URL and the
 * loopback redirect URI it is waiting for.
 *
 * The engine is Mozilla GeckoView, a Firefox engine, not a WebView.
 * Google refuses sign-in from a WebView it recognises (403
 * disallowed_useragent), and a WebView carries the recognisable `wv`
 * token even when the user agent is spoofed. GeckoView looks like a
 * real Firefox, so the sign-in goes through. If a Google page still
 * fails to load, this shows a plain message with a one-tap "open in
 * Chrome" button, so the sign-in is not a dead end: the fallback is
 * the person's choice, not an automatic redirect.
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

    private val geckoController = GeckoAuthController()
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
                if (geckoController.canGoBack) {
                    geckoController.goBack()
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
                    onUrlChange = { url -> currentUrl = url },
                    onLoopbackRedirect = { finishWith(Activity.RESULT_OK) },
                    onLoadingChange = { loading -> isLoading = loading },
                    onGoogleBlocked = { googleBlocked = true },
                )
            }
        }
    }

    override fun onDestroy() {
        geckoController.close()
        super.onDestroy()
    }

    /** Finish once, persisting the sign-in cookies first. */
    private fun finishWith(resultCode: Int) {
        if (finished) return
        finished = true
        // The WebView cookie store is unused now; GeckoView keeps its own
        // cookies and persists them itself. This flush is kept so a
        // WebView-based sign-in elsewhere in the app still persists.
        InAppAuthWebView.flushCookies()
        setResult(resultCode)
        finish()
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
        onUrlChange: (String) -> Unit,
        onLoopbackRedirect: (String) -> Unit,
        onLoadingChange: (Boolean) -> Unit,
        onGoogleBlocked: () -> Unit,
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
                    GeckoAuthView(
                        url = authUrl,
                        redirectUri = redirectUri,
                        controller = geckoController,
                        modifier = Modifier.fillMaxSize(),
                        onUrlChange = onUrlChange,
                        onLoopbackRedirect = onLoopbackRedirect,
                        onLoadingChange = onLoadingChange,
                        onGoogleBlocked = onGoogleBlocked,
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
