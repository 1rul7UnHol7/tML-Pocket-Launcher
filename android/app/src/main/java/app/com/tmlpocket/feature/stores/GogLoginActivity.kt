package app.com.tmlpocket.feature.stores

import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import app.com.tmlpocket.feature.launcher.LauncherSettings
import app.com.tmlpocket.feature.launcher.LauncherStrings
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.toArgb
import app.com.tmlpocket.feature.launcher.launcherThemeStyle
import app.com.tmlpocket.feature.launcher.ui.launcherColors
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt

class GogLoginActivity : ComponentActivity() {
    private lateinit var browser: WebView

    private var refreshTheme: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val address = intent.getStringExtra("url")?.let(Uri::parse)
        if (address == null || address.scheme != "https" || address.encodedAuthority != "auth.gog.com" || address.encodedPath != "/auth") {
            finish()
            return
        }
        val settings = LauncherSettings(this)
        val localized = settings.localizedContext()
        val labels = LauncherStrings(resources)
        fun label(text: String) = labels.translate(localized.resources.configuration.locales[0].language, text)
        setFinishOnTouchOutside(false)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
        val host = TextView(this).apply { text = address.host; setPadding((12 * resources.displayMetrics.density).roundToInt(), 0, 0, 0) }
        header.addView(host, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = localized.getString(android.R.string.cancel)
            setOnClickListener { finish() }
        })
        root.addView(header, -1, -2)
        val retry = Button(this).apply { text = label("重试"); visibility = View.GONE }
        root.addView(retry, -1, -2)
        browser = WebView(this)
        val page = FrameLayout(this)
        page.addView(browser, -1, -1)
        val loading = FrameLayout(this).apply {
            isClickable = true
        }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            contentDescription = label("加载中")
        }
        loading.addView(progress, FrameLayout.LayoutParams(-1, (5 * resources.displayMetrics.density).roundToInt(), Gravity.TOP))
        page.addView(loading, -1, -1)
        root.addView(page, LinearLayout.LayoutParams(-1, 0, 1f))
        lateinit var colors: ColorScheme
        refreshTheme = {
            val preferences = settings.read()
            val dark = when (preferences.optString("theme")) {
                "dark", "tml" -> true
                "light" -> false
                else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            }
            colors = launcherColors(preferences.launcherThemeStyle, dark)
            val background = colors.background.toArgb()
            window.setBackgroundDrawable(ColorDrawable(background))
            root.setBackgroundColor(background)
            loading.setBackgroundColor(background)
            browser.setBackgroundColor(background)
            host.setTextColor(colors.onBackground.toArgb())
            (header.getChildAt(1) as Button).setTextColor(colors.primary.toArgb())
            progress.indeterminateTintList = ColorStateList.valueOf(colors.primary.toArgb())
            if (browser.url?.let(Uri::parse)?.host == "login.gog.com") browser.evaluateJavascript(loginLayout(colors), null)
        }
        refreshTheme?.invoke()
        setContentView(root)
        sizeDialog()

        fun failed() {
            browser.visibility = View.GONE
            loading.visibility = View.GONE
            header.visibility = View.VISIBLE
            retry.visibility = View.VISIBLE
        }
        retry.setOnClickListener {
            retry.visibility = View.GONE
            browser.visibility = View.VISIBLE
            loading.visibility = View.VISIBLE
            browser.loadUrl(address.toString())
        }
        browser.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        browser.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                val domain = Uri.parse(url).host
                host.text = domain
                header.visibility = if (domain in setOf("auth.gog.com", "login.gog.com")) View.GONE else View.VISIBLE
                loading.visibility = View.VISIBLE
            }
            override fun onPageFinished(view: WebView, url: String) {
                val uri = Uri.parse(url)
                if (uri.scheme == "https" && uri.host == "login.gog.com") {
                    view.evaluateJavascript(loginLayout(colors)) {
                        if (view.url == url) loading.visibility = View.GONE
                    }
                } else if (view.url == url) loading.visibility = View.GONE
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (!request.isForMainFrame) return false
                if (uri.toString() == LOGIN_CANCEL_URI) {
                    setResult(RESULT_CANCELED)
                    finish()
                    return true
                }
                if (uri.scheme != "https") return true
                if (uri.encodedAuthority != "embed.gog.com" || uri.encodedPath != "/on_login_success") return false
                val code = gogCallbackCode(uri, address)
                if (code == null) failed() else {
                    setResult(RESULT_OK, Intent().putExtra("code", code))
                    finish()
                }
                return true
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) failed()
            }
            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame && response.statusCode >= 400) failed()
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (browser.visibility == View.VISIBLE && browser.canGoBack()) browser.goBack() else finish()
            }
        })
        browser.loadUrl(address.toString())
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshTheme?.invoke()
        sizeDialog()
    }

    private fun sizeDialog() {
        val config = resources.configuration
        val density = resources.displayMetrics.density
        val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
        window.setGravity(Gravity.CENTER)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        val width = if (landscape) (config.screenWidthDp * .30f).coerceIn(254f, 390f)
            else minOf(config.screenWidthDp * .96f, 390f)
        window.setLayout((width * density).roundToInt(), WindowManager.LayoutParams.MATCH_PARENT)
    }

    override fun onDestroy() {
        if (::browser.isInitialized) {
            browser.stopLoading()
            (browser.parent as? FrameLayout)?.removeView(browser)
            browser.destroy()
        }
        super.onDestroy()
    }
}

@Composable
internal fun InlineGogLogin(address: Uri, colors: ColorScheme, language: String, onCancel: () -> Unit,
                            onFailure: () -> Unit, onCode: (String) -> Unit) {
    val cancel by rememberUpdatedState(onCancel)
    val fail by rememberUpdatedState(onFailure)
    val complete by rememberUpdatedState(onCode)
    val theme by rememberUpdatedState(colors)
    var loading by remember(address) { mutableStateOf(true) }
    var navigation by remember(address) { mutableIntStateOf(0) }
    LaunchedEffect(address, navigation, loading) {
        if (loading) {
            kotlinx.coroutines.delay(60000)
            fail()
        }
    }
    var domain by remember(address) { mutableStateOf(address.host.orEmpty()) }
    Column(Modifier.fillMaxSize()) {
        if (domain !in setOf("auth.gog.com", "login.gog.com")) androidx.compose.material3.Text(domain)
        Box(Modifier.fillMaxSize()) {
            key(address, language) {
                AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx -> WebView(ctx).apply {
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        useWideViewPort = true
                        allowFileAccess = false
                        allowContentAccess = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    }
                    addOnLayoutChangeListener { view, l, t, r, b, oldL, oldT, oldR, oldB ->
                        if (r - l != oldR - oldL || b - t != oldB - oldT) {
                            (view as WebView).syncGogPanelSize()
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        private var delivered = false

                        private fun handleCallback(uri: Uri): Boolean {
                            if (uri.scheme != "https" || uri.encodedAuthority != "embed.gog.com" || uri.encodedPath != "/on_login_success") return false
                            if (!delivered) {
                                delivered = true
                                val code = gogCallbackCode(uri, address)
                                if (code == null) fail() else complete(code)
                            }
                            return true
                        }

                        override fun onPageCommitVisible(view: WebView, url: String) {
                            if (handleCallback(Uri.parse(url))) return
                            if (view.url == url) applyPageStyle(view, url)
                        }

                        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                            val uri = Uri.parse(url)
                            if (handleCallback(uri)) return
                            navigation++
                            domain = uri.host.orEmpty()
                            loading = true
                        }
                        override fun onPageFinished(view: WebView, url: String) {
                            if (handleCallback(Uri.parse(url)) || view.url != url) return
                            applyPageStyle(view, url)
                        }
                        private fun applyPageStyle(view: WebView, url: String) {
                            if (Uri.parse(url).host in setOf("login.gog.com", "auth.gog.com")) view.evaluateJavascript(loginLayout(theme, inline = true, english = language == "en")) {
                                if (view.url == url) {
                                    view.syncGogPanelSize()
                                    loading = false
                                }
                            } else loading = false
                        }
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (!request.isForMainFrame) return false
                            val uri = request.url
                            if (uri.toString() == LOGIN_CANCEL_URI) { cancel(); return true }
                            if (uri.scheme != "https") return true
                            return handleCallback(uri)
                        }
                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (request.isForMainFrame) fail()
                        }
                        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                            if (!request.isForMainFrame || response.statusCode < 400) return
                            // The identity provider can return an actionable HTML form with a 4xx status.
                            // Keep it in this WebView so its session, validation messages and next step survive.
                            val officialForm = request.url.scheme == "https" && request.url.host == "login.gog.com" &&
                                response.mimeType?.substringBefore(';')?.trim()?.equals("text/html", ignoreCase = true) == true
                            if (!officialForm) fail()
                        }
                    }
                    val languageTag = when (language) {
                        "en" -> "en-US,en;q=0.9"
                        "zh" -> "zh-CN,zh;q=0.9"
                        else -> null
                    }
                    if (languageTag == null) loadUrl(address.toString())
                    else loadUrl(address.toString(), mapOf("Accept-Language" to languageTag))
                } }, onRelease = { it.stopLoading(); it.destroy() }, update = {})
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.primary)
        }
    }
}

// Android can report a smaller CSS viewport than the actual inline panel after rotation.
private fun WebView.syncGogPanelSize() {
    if (width <= 0 || height <= 0 || url?.let(Uri::parse)?.host !in setOf("auth.gog.com", "login.gog.com")) return
    evaluateJavascript("""
        (() => {
            if (!['https://login.gog.com', 'https://auth.gog.com'].includes(location.origin)) return;
            const root = document.documentElement;
            const height = Math.floor($height / $width * root.clientWidth);
            if (height > 0) root.style.setProperty('--launcher-panel-height', height + 'px');
        })();
    """.trimIndent(), null)
}

// Reflow the official controls without changing their font size or scale.
private fun cssColor(color: androidx.compose.ui.graphics.Color) = "#%06x".format(color.toArgb() and 0xffffff)

private const val LOGIN_CANCEL_URI = "tml-launcher://gog/cancel"

private fun loginLayout(colors: ColorScheme, inline: Boolean = false, english: Boolean = false) = """
(() => {
    if (!['https://login.gog.com', 'https://auth.gog.com'].includes(location.origin)) return;
    const root = document.documentElement;
    root.style.setProperty('--launcher-bg', '${cssColor(colors.background)}');
    root.style.setProperty('--launcher-input', '${cssColor(colors.surfaceVariant)}');
    root.style.setProperty('--launcher-panel', '${cssColor(if (inline) colors.background else colors.surface)}');
    root.style.setProperty('--launcher-text', '${cssColor(colors.onSurface)}');
    root.style.setProperty('--launcher-edge', '${cssColor(colors.outlineVariant)}');
    root.style.setProperty('--launcher-link', '${cssColor(colors.primary)}');
    // GOG may still serve Chinese copy after the authorization redirect.
    if ($english) {
        const form = document.querySelector('.js-modal-box[data-content-type="loginForm"]');
        if (form) {
            form.lang = 'en';
            const labels = new Map([
                ['电子邮件', 'Email address'], ['密码', 'Password'], ['登录', 'Sign in'],
                ['现在登录', 'Sign in'], ['密码重置', 'Reset password'], ['立即注册', 'Sign up'],
                ['错误的电子邮件地址', 'Invalid email address'], ['需要密码', 'Password is required'],
                ['更改账户', 'Change account'], ['更改账号', 'Change account']
            ]);
            for (const node of form.querySelectorAll('label, .form__title--text, .btn--main, .footer__link, .field__msg')) {
                for (const child of node.childNodes) {
                    if (child.nodeType !== Node.TEXT_NODE) continue;
                    const text = labels.get(child.textContent.trim());
                    if (text) child.textContent = text;
                }
            }
            for (const field of form.querySelectorAll('.field__input')) {
                const hint = labels.get(field.placeholder);
                if (hint) field.placeholder = hint;
            }
        }
    }
    if (document.getElementById('launcher-login-layout')) return;
    // Autofill can commit a field without firing input. Revalidate before GOG's click handler.
    document.addEventListener('click', event => {
        const button = event.target instanceof Element && event.target.closest('form.js-login-form button[type="submit"]');
        if (button) button.form.querySelectorAll('input[data-input-type="user"]').forEach(field => {
            field.dispatchEvent(new Event('update'));
        });
    }, true);
    // GOG resets its cached validation on keydown or its own 'update' event.
    // Android autofill, paste and IMEs can edit fields without a keydown.
    document.addEventListener('input', event => {
        const field = event.target;
        if (field instanceof HTMLInputElement && field.matches('form.js-login-form input[data-input-type="user"]')) {
            field.dispatchEvent(new Event('update'));
        }
    });
    window.addEventListener('click', event => {
        if (!(event.target instanceof Element) || !event.target.closest('button.js-close-modal[data-action="close"]')) return;
        event.preventDefault();
        event.stopImmediatePropagation();
        location.assign('$LOGIN_CANCEL_URI');
    }, true);
    const style = document.createElement('style');
    style.id = 'launcher-login-layout';
    style.textContent = `
        html, body { background: var(--launcher-bg) !important; color: var(--launcher-text); }
        body._modal, body._modal :is(.form, .form__title, .form__description, label, input, button,
            .btn, .platform-padding-left, .form__separator-text, .field__msg, .footer__link) {
            font-family: system-ui, sans-serif !important;
            letter-spacing: normal;
        }
        body._modal input::placeholder { font-family: inherit !important; }
        .form--login :is(.btn, .platform-padding-left, .form__separator-text) {
            text-transform: none !important; font-weight: 500;
        }
        body._modal ._modal__box, body._modal ._modal__content-wrapper, body._modal ._modal__content-item,
        body._modal form, body._modal .footer, body._modal .form__separator-text {
            background: var(--launcher-panel) !important; color: var(--launcher-text) !important;
        }
        body._modal .form__title, body._modal .form__description, body._modal label { color: var(--launcher-text); text-shadow: none; }
        body._modal input.field__token, body._modal input[autocomplete="one-time-code"] {
            background: var(--launcher-input) !important; color: var(--launcher-text) !important;
            border-color: var(--launcher-edge); caret-color: var(--launcher-link);
        }
        .js-modal-box[data-content-type="loginForm"], .form--login,
        .js-modal-box[data-content-type="loginForm"] .footer, .form--login .form__separator-text {
            background: var(--launcher-panel) !important; color: var(--launcher-text);
        }
        .js-modal-box[data-content-type="loginForm"] { box-shadow: none; }
        .form--login .field__input {
            background: var(--launcher-input) !important; color: var(--launcher-text) !important;
            border-color: var(--launcher-edge); text-shadow: none;
        }
        .form--login .field__input::placeholder, .form--login .form__field label { color: var(--launcher-text); }
        .form--login .field__input:focus { outline: 2px solid var(--launcher-link); }
        .form--login .form__title, .form--login .form__separator-text { color: var(--launcher-text); text-shadow: none; }
        .js-modal-box[data-content-type="loginForm"] .footer { border-color: var(--launcher-edge); }
        .js-modal-box[data-content-type="loginForm"] .footer__link { color: var(--launcher-link); text-shadow: none; }
        .js-modal-box.is-active[data-content-type="loginForm"] {
            --panel-height: var(--launcher-panel-height, 100vh);
            width: 100%; max-width: none; box-sizing: border-box; vertical-align: top;
            max-height: none !important; height: auto !important; overflow: visible !important;
        }
        .js-modal-box[data-content-type="loginForm"] ._modal__content-wrapper,
        .js-modal-box[data-content-type="loginForm"] ._modal__content-item,
        .js-modal-box[data-content-type="loginForm"] .form--login {
            box-sizing: border-box; width: 100%; min-width: 0; max-width: none;
        }
        .js-modal-box[data-content-type="loginForm"] ._modal__content-item {
            display: flex; flex-direction: column; min-height: var(--panel-height, 100vh) !important;
        }
        .js-modal-box[data-content-type="loginForm"] .form--login {
            display: flex; flex-direction: column; flex: 1 0 auto; padding: 8px 14px;
            justify-content: space-between;
        }
        .js-modal-box[data-content-type="loginForm"] .form__fieldset--login-fields {
            row-gap: clamp(0px, calc((var(--panel-height) - 275px) * .10), 18px);
        }
        .js-modal-box[data-content-type="loginForm"] .form__title {
            flex: 0 0 clamp(28px, calc((var(--panel-height) - 274px) * .55 + 35px), 88px);
        }
        .form--login .form__buttons-container { margin-bottom: 0; }
        .js-modal-box[data-content-type="loginForm"] .footer { flex: none; }
        .form--login .form__title { margin: 0 0 6px; }
        .form--login .form__field { margin: 4px 0; }
        .form--login .form__separator { margin: 5px 0; }
        .js-modal-box[data-content-type="loginForm"] .footer { padding: 7px 0; }
        .js-modal-box.is-active:has(input.field__token) {
            width: 100%; max-width: none; max-height: none; height: auto;
            background: var(--launcher-panel); color: var(--launcher-text);
        }
        .form--login .form__fieldset { margin-block: 0; }
        .form--login .form__fieldset--login-fields { display: grid; grid-template-columns: minmax(0, 1fr); }
        .form--login .form__fieldset--login-button { width: 60%; min-width: 140px; margin-inline: auto; }
        .form--login .external-login-methods { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: clamp(4px, 2vw, 14px); }
        .form--login .external-login-methods > * { min-width: 0; }
        .form--login .external-login-methods .btn { padding-inline: 0; justify-content: center; min-width: 0; }
        .form--login .external-login-methods .platform-padding-left { padding-left: 4px; white-space: nowrap; }
        .js-modal-box[data-content-type="loginForm"] .footer { display: flex; justify-content: center; align-items: center; gap: 6vw; }
        @media (max-width: 385px) {
            .form--login .external-login-methods .btn svg { display: none !important; }
            .form--login .external-login-methods .platform-padding-left { padding-left: 0; }
        }
        .form--login .form__title {
            display: flex; align-items: center; justify-content: center;
            padding: 0; flex: 1 0 28px; min-height: 28px;
        }
        .form--login .form__title--text { display: none; }
        .form--login .form__title .gog-logo {
            display: block; margin: 0; width: 76px; height: 100%; max-height: 69px;
            fill: var(--launcher-text); color: var(--launcher-text);
        }
        .form--login .form__fieldset--agreements:empty { display: none; }
        .form--login .form__fieldset--login-button .btn-slot { margin: 6px 0 0; }
        @media (max-height: 420px) {
            .js-modal-box[data-content-type="loginForm"] .form--login { padding: 3px 8px; }
            .form--login .form__field, .form--login .form__separator, .form--login .form__title { margin-block: 2px; }
            .js-modal-box[data-content-type="loginForm"] .footer { padding-block: 3px; }
        }
        @media (max-height: 274px) {
            .form--login .form__separator { display: none; }
            .form--login .form__buttons-container { margin-top: 4px; }
            .form--login .form__title { height: clamp(24px, calc(100vh - 231px), 36px); }
            .form--login .form__fieldset--login-button .btn-slot { margin-top: 2px; }
            .js-modal-box[data-content-type="loginForm"] .footer { padding-block: 1px; }
        }`;
    // Use the CSSOM on WebViews that support it. An inline style element alone can be
    // refused by the site policy even when evaluateJavascript completed successfully.
    try {
        const sheet = new CSSStyleSheet();
        sheet.replaceSync(style.textContent);
        document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
        style.textContent = '';
    } catch (_) { /* Older WebViews use the style element below. */ }
    document.head.appendChild(style);
})();
"""

internal fun gogCallbackCode(uri: Uri, initial: Uri): String? {
    if (uri.scheme != "https" || uri.encodedAuthority != "embed.gog.com" || uri.encodedPath != "/on_login_success") return null
    val state = uri.getQueryParameter("state")
    if (state != null && state != initial.getQueryParameter("state")) return null
    return uri.getQueryParameter("code")?.takeIf { it.isNotBlank() && it.length <= 8192 }
}
