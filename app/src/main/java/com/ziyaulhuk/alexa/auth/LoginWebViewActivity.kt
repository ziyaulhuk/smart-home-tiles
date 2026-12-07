package com.ziyaulhuk.alexa.auth

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ziyaulhuk.alexa.AlexaMarketplace
import com.ziyaulhuk.alexa.R
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Interactive Amazon sign-in. The user types the password only into Amazon's
 * page; this activity never reads it. On success it captures the PKCE
 * authorization code, registers the pseudo-device, exchanges the refresh token
 * for Alexa cookies, and stores the result encrypted.
 */
class LoginWebViewActivity : ComponentActivity() {

    private lateinit var marketplace: AlexaMarketplace
    private lateinit var identity: DeviceIdentity
    private lateinit var webView: WebView
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var retry: Button

    private val authClient = AuthClient()
    private val secureStore by lazy { SecureSessionStore(this) }
    private val processing = AtomicBoolean(false)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        marketplace = AlexaMarketplace.fromName(intent.getStringExtra(EXTRA_MARKETPLACE))
        identity = Pkce.makeIdentity()

        status = TextView(this).apply {
            text = getString(R.string.login_loading)
            setTextColor(Color.parseColor("#1B1B1F"))
            textSize = 15f
            setPadding(32, 32, 32, 12)
        }
        progress = ProgressBar(this).apply {
            visibility = View.VISIBLE
            setPadding(32, 0, 32, 8)
        }
        retry = Button(this).apply {
            text = getString(R.string.login_retry)
            visibility = View.GONE
            setOnClickListener {
                retry.visibility = View.GONE
                startLogin()
            }
        }
        webView = WebView(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            addView(status)
            addView(progress)
            addView(
                webView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ),
            )
            addView(retry)
        }
        setContentView(root)

        configureWebView()
        startLogin()
    }

    private fun configureWebView() {
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        // Mirror the cookie-proxy flow: these values exist before the sign-in
        // page loads. They survive into the /ap/maplanding request.
        val cookieUrl = "https://${marketplace.loginHost}"
        CookieManager.getInstance().setCookie(cookieUrl, "frc=${identity.frc}; Path=/; Secure")
        CookieManager.getInstance().setCookie(cookieUrl, "map-md=${identity.mapMd}; Path=/; Secure")
        CookieManager.getInstance().flush()

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = AlexaAuthConstants.LOGIN_USER_AGENT
            builtInZoomControls = false
            displayZoomControls = false
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean = handleUrl(request.url.toString())

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                handleUrl(url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (!url.contains("/ap/maplanding") && !processing.get()) {
                    status.text = getString(R.string.login_page_ready)
                }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (request.isForMainFrame && !processing.get()) {
                    status.text = getString(R.string.login_network_error, error.description)
                }
            }
        }
    }

    private fun startLogin() {
        processing.set(false)
        progress.visibility = View.VISIBLE
        status.text = getString(R.string.login_loading)
        webView.loadUrl(authClient.buildLoginUrl(marketplace, identity))
    }

    /** Returns true when this URL is the OAuth landing page and was consumed. */
    private fun handleUrl(url: String): Boolean {
        if (!url.startsWith("https://${marketplace.loginHost}/ap/maplanding")) return false
        if (!processing.compareAndSet(false, true)) return true

        webView.stopLoading()
        val code = runCatching {
            Uri.parse(url).getQueryParameter("openid.oa2.authorization_code")
        }.getOrNull()

        if (code.isNullOrBlank()) {
            showError(getString(R.string.login_missing_code))
            return true
        }
        completeLogin(code)
        return true
    }

    private fun completeLogin(authorizationCode: String) {
        status.text = getString(R.string.login_exchanging)
        progress.visibility = View.VISIBLE

        lifecycleScope.launch {
            try {
                val webCookies = LinkedHashMap<String, String>()
                webCookies.putAll(
                    parseCookieHeader(
                        CookieManager.getInstance()
                            .getCookie("https://${marketplace.loginHost}"),
                    ),
                )
                webCookies.putAll(
                    parseCookieHeader(
                        CookieManager.getInstance().getCookie("https://${marketplace.domain}"),
                    ),
                )

                val tokens = authClient.register(
                    marketplace = marketplace,
                    identity = identity,
                    authorizationCode = authorizationCode,
                    webViewCookies = webCookies,
                )

                status.text = getString(R.string.login_cookie_exchange)
                val exchange = authClient.exchangeCookies(marketplace, tokens.refreshToken)
                if (exchange.cookies.isEmpty()) {
                    throw IllegalStateException(
                        "Amazon returned no Alexa session cookies after registration.",
                    )
                }

                val cookies = webCookies
                    .mergeCookies(tokens.websiteCookies)
                    .mergeCookies(exchange.cookies)

                status.text = getString(R.string.login_api_base)
                val apiBase = withTimeoutOrNull(8_000L) {
                    runCatching {
                        authClient.fetchApiBase(marketplace, cookies).websiteApiUrl
                    }.getOrNull()
                }

                val session = AlexaSession(
                    marketplace = marketplace,
                    accessToken = tokens.accessToken,
                    refreshToken = tokens.refreshToken,
                    accessExpiresAtEpochSeconds =
                        System.currentTimeMillis() / 1000L + tokens.expiresInSeconds,
                    deviceId = identity.deviceId,
                    deviceSerial = identity.deviceSerial,
                    frc = identity.frc,
                    mapMd = identity.mapMd,
                    cookies = cookies,
                    csrf = null,
                    apiBase = apiBase,
                    userAgent = AlexaAuthConstants.API_USER_AGENT,
                )

                if (!secureStore.save(session)) {
                    throw IllegalStateException(
                        "Could not store the session in Android Keystore.",
                    )
                }

                status.text = getString(R.string.login_success)
                // The encrypted copy is now the only copy we need; drop the
                // WebView's Amazon web-session cookies.
                runCatching {
                    CookieManager.getInstance().removeAllCookies(null)
                    CookieManager.getInstance().flush()
                }
                setResult(
                    RESULT_OK,
                    Intent().putExtra(EXTRA_MARKETPLACE, marketplace.name),
                )
                finish()
            } catch (t: Throwable) {
                val message = when (t) {
                    is AlexaHttpException ->
                        "${t.message} ${t.bodyExcerpt}".trim()

                    else -> t.message ?: t.javaClass.simpleName
                }
                showError(getString(R.string.login_failed, message))
            }
        }
    }

    private fun showError(message: String) {
        processing.set(false)
        progress.visibility = View.GONE
        status.text = message
        retry.visibility = View.VISIBLE
    }

    override fun onDestroy() {
        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_MARKETPLACE = "marketplace"
    }
}
