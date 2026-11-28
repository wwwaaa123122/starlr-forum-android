package com.starlr.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.starlr.app.ui.theme.StarlrTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 应用内人机验证（Turnstile WebView）。
 *
 * 为什么不再依赖远端 `/app-auth` 桥接页：
 * 桥接页曾因站点 CSP（`script-src` 无 `unsafe-inline`）拦截内联脚本而整页失效，
 * 导致所有 App 版本的登录都卡在「正在加载…」。这里把 Turnstile 组件直接内嵌到 App：
 * 页面由 APK 内置、以站点 origin 作为 base URL 加载，只负责产出 token；
 * 账号密码仍由应用内直接调 `/api/auth/login`（或 register）提交，不再需要 preauth/ticket 中转。
 *
 * 若内嵌验证不可用（WebView 被限制、域名未授权、网络阻断），登录页会露出「网页登录（SSO）」兜底。
 */
class TurnstileActivity : ComponentActivity() {

    private var webView: WebView? = null
    private var finished = false
    private var pageLoaded = false
    private var error by mutableStateOf<String?>(null)
    private var reloadKey by mutableIntStateOf(0)

    private val siteKey: String by lazy { intent?.getStringExtra(EXTRA_SITE_KEY).orEmpty() }
    private val origin: String? by lazy { TurnstilePage.normalizeOrigin(intent?.getStringExtra(EXTRA_ORIGIN)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!TurnstilePage.isValidSiteKey(siteKey) || origin == null) {
            finishWithError("人机验证配置无效，请稍后重试")
            return
        }

        onBackPressedDispatcher.addCallback(this) { cancel() }

        setContent {
            StarlrTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = { cancel() }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "返回",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "安全验证",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Spacer(Modifier.height(4.dp))

                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            val template = remember {
                                runCatching {
                                    assets.open("turnstile.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
                                }.getOrNull()
                            }
                            if (template == null) {
                                CenterMessage("人机验证页面缺失，请更新应用后重试")
                            } else {
                                key(reloadKey) {
                                    TurnstileWebView(
                                        html = TurnstilePage.render(template, siteKey),
                                        origin = origin!!,
                                        onWebView = { webView = it },
                                        onToken = { finishWithToken(it) },
                                        onPageLoaded = { pageLoaded = true },
                                        onLoadError = { error = it },
                                        onDestroyed = { webView = null },
                                    )
                                }
                            }
                        }

                        error?.let { message ->
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                                Text(
                                    message,
                                    color = MaterialTheme.colorScheme.error,
                                    fontSize = 13.sp,
                                )
                                Row {
                                    TextButton(onClick = {
                                        error = null
                                        pageLoaded = false
                                        reloadKey++
                                    }) { Text("重试") }
                                    TextButton(onClick = { cancel() }) { Text("取消") }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 兜底超时：页面本身 15s 会提示脚本加载失败；这里只处理 WebView 完全没加载出页面的情况
        lifecycleScope.launch {
            delay(30_000)
            if (!finished && !pageLoaded && error == null) {
                error = "人机验证加载超时，请检查网络后重试"
            }
        }
    }

    private fun finishWithToken(token: String) {
        if (finished) return
        finished = true
        setResult(RESULT_OK, Intent().putExtra(EXTRA_TOKEN, token))
        finish()
    }

    private fun finishWithError(message: String) {
        if (finished) return
        finished = true
        setResult(RESULT_CANCELED, Intent().putExtra(EXTRA_ERROR, message))
        finish()
    }

    private fun cancel() {
        if (finished) return
        finished = true
        setResult(RESULT_CANCELED)
        finish()
    }

    override fun onDestroy() {
        webView?.let { view ->
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            view.destroy()
        }
        webView = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SITE_KEY = "site_key"
        const val EXTRA_ORIGIN = "origin"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_ERROR = "error"

        fun intent(context: Context, siteKey: String, origin: String): Intent =
            Intent(context, TurnstileActivity::class.java)
                .putExtra(EXTRA_SITE_KEY, siteKey)
                .putExtra(EXTRA_ORIGIN, origin)
    }
}

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
private fun TurnstileWebView(
    html: String,
    origin: String,
    onWebView: (WebView) -> Unit,
    onToken: (String) -> Unit,
    onPageLoaded: () -> Unit,
    onLoadError: (String) -> Unit,
    onDestroyed: () -> Unit,
) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.mediaPlaybackRequiresUserGesture = true
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                settings.setSupportZoom(false)
                settings.builtInZoomControls = false
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                // Turnstile 要求会话内 UA 一致；去掉 WebView 标记（在首次加载前设置一次）
                settings.userAgentString = settings.userAgentString.replace("; wv)", "")

                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                val self = this
                addJavascriptInterface(object {
                    @JavascriptInterface
                    fun onToken(token: String?) {
                        if (!TurnstilePage.isValidToken(token)) return
                        // View.post 回到主线程（JS 接口回调运行在 WebView 的 JS 线程）
                        self.post { onToken(token!!) }
                    }
                }, "StarlrBridge")

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!request.isForMainFrame) return false
                        return handleNavigation(request.url, onToken, onLoadError)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                        handleNavigation(Uri.parse(url), onToken, onLoadError)

                    override fun onPageFinished(view: WebView, url: String?) {
                        onPageLoaded()
                    }

                    override fun onReceivedError(
                        view: WebView,
                        request: WebResourceRequest,
                        err: WebResourceError,
                    ) {
                        if (request.isForMainFrame) {
                            onLoadError("人机验证页面加载失败（${err.errorCode}），请检查网络后重试")
                        }
                    }
                }

                onWebView(this)
                loadDataWithBaseURL("$origin/", html, "text/html", "utf-8", null)
            }
        },
        onRelease = { view ->
            onDestroyed()
            view.destroy()
        },
    )
}

private fun handleNavigation(uri: Uri, onToken: (String) -> Unit, onLoadError: (String) -> Unit): Boolean {
    if (uri.scheme == "starlr-turnstile") {
        when (uri.host) {
            "token" -> {
                val value = uri.getQueryParameter("value")
                if (TurnstilePage.isValidToken(value)) onToken(value!!)
                else onLoadError("人机验证未返回有效凭证，请重试")
            }
            "error" -> onLoadError("人机验证失败，请重试")
        }
        return true
    }
    // 主框架只允许 about:blank（Turnstile 内部 iframe），其余跳转一律拦截
    return uri.scheme != "about"
}

@Composable
private fun CenterMessage(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
    }
}
