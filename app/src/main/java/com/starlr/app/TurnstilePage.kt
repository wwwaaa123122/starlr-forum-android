package com.starlr.app

import java.net.URI

/**
 * 内嵌人机验证页的纯逻辑（可单元测试，不依赖 WebView）。
 *
 * 设计要点：
 * - Turnstile 不能在原生层运行，官方支持在 WebView 中加载一个网页来渲染组件；
 * - 页面用 `loadDataWithBaseURL(站点 origin, html)` 加载：文档 origin 仍是站点自身，
 *   满足 sitekey 的 Hostname Management / 安全上下文要求，同时不依赖远端桥接页（避免其 CSP/部署问题）；
 * - sitekey 来自 `/api/config`，注入前做字符白名单 + JS 字符串转义，防止拼进 HTML/JS 造成注入。
 */
object TurnstilePage {

    private val SITE_KEY_RE = Regex("^[A-Za-z0-9_-]{8,128}$")

    /** Turnstile token 的合理形状：非空、无空白/控制字符、长度有上限 */
    fun isValidToken(token: String?): Boolean {
        if (token.isNullOrBlank()) return false
        if (token.length > 4096) return false
        return token.none { it.isWhitespace() || it.isISOControl() }
    }

    fun isValidSiteKey(key: String?): Boolean = key != null && SITE_KEY_RE.matches(key)

    /**
     * 归一化为 `scheme://host[:port]`（丢弃 path/query/fragment）。
     * 只接受 http/https；带 userinfo 的地址拒绝。非法输入返回 null。
     */
    fun normalizeOrigin(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        if (uri.userInfo != null) return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        return if (uri.port > 0) "$scheme://$host:${uri.port}" else "$scheme://$host"
    }

    /** 把 sitekey 注入 HTML 模板（模板占位符 `__SITE_KEY__`） */
    fun render(template: String, siteKey: String): String {
        require(isValidSiteKey(siteKey)) { "invalid sitekey" }
        val escaped = siteKey
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("'", "\\'")
            .replace("<", "\\u003c")
        return template.replace("__SITE_KEY__", escaped)
    }
}
