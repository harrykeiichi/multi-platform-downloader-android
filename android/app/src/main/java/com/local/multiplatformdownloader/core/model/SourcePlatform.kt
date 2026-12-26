package com.local.multiplatformdownloader.core.model

import java.net.URI

// 國際版只允許已知正式域名，唔接受相似或任意子域名。
internal fun isRednoteHost(host: String): Boolean = host == "rednote.com" || host == "www.rednote.com"

internal const val REDNOTE_HOME_URL = "https://www.rednote.com/"
internal const val REDNOTE_LOGIN_URL = "https://www.rednote.com/login"

// 登入憑證只保留喺記憶體，按實際目的地主機取用；唔會同中國版或短網址共用。
// 唔用 data class，避免自動產生 toString() 將憑證內容寫入日誌。
class RednoteCookies(
    private val www: String = "",
    private val apex: String = "",
) {
    internal val hasAny: Boolean get() = www.isNotBlank() || apex.isNotBlank()
    internal fun forHost(host: String): String = when (host.lowercase()) {
        "www.rednote.com" -> www
        "rednote.com" -> apex
        else -> ""
    }
}

// 只允許正式 HTTPS 登入網站，拒絕其他主機、非標準埠及嵌入帳戶資料嘅 URL。
internal fun isTrustedRednoteWebUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return uri.scheme.equals("https", true) && uri.userInfo == null &&
        uri.port in setOf(-1, 443) && isRednoteHost(uri.host.orEmpty().lowercase())
}

internal fun isRednoteLoginUrl(url: String): Boolean {
    if (!isTrustedRednoteWebUrl(url)) return false
    val path = URI(url).path.orEmpty().trimEnd('/').lowercase()
    return path == "/login" || path.startsWith("/login/") ||
        path == "/accounts/login" || path.startsWith("/accounts/login/")
}

internal fun isMainlandXiaohongshuHost(host: String): Boolean =
    host == "xiaohongshu.com" || host.endsWith(".xiaohongshu.com")

// 圖片／影片伺服器同登入網站分開驗證，防止誤認相似域名。
internal fun isRednoteCdnHost(host: String): Boolean =
    host.equals("rednotecdn.com", true) || host.endsWith(".rednotecdn.com", true)

internal fun isMainlandXhsCdnHost(host: String): Boolean =
    host.equals("xhscdn.com", true) || host.endsWith(".xhscdn.com", true)

internal fun isXhsCdnHost(host: String): Boolean =
    isMainlandXhsCdnHost(host) || isRednoteCdnHost(host)

// 只將已知 CDN 嘅 HTTP 升級為 HTTPS；保留原始編碼及簽名參數。
internal fun upgradeXhsCdnUrl(url: String): String {
    val uri = runCatching { URI(url) }.getOrNull() ?: return url
    val host = uri.host.orEmpty()
    if (!uri.scheme.equals("http", true) || !isXhsCdnHost(host) ||
        uri.userInfo != null || uri.port !in setOf(-1, 80, 443)
    ) return url
    return buildString {
        append("https://").append(host)
        if (uri.port == 443) append(":443")
        append(uri.rawPath.orEmpty())
        uri.rawQuery?.let { append('?').append(it) }
        uri.rawFragment?.let { append('#').append(it) }
    }
}

enum class SourcePlatform(
    val wireValue: String,
    val displayName: String,
    val homeUrl: String,
    val loginUrl: String,
    val referer: String,
    val anonymousFirst: Boolean,
) {
    DOUYIN(
        wireValue = "douyin",
        displayName = "抖音",
        homeUrl = "https://www.douyin.com/",
        loginUrl = "https://www.douyin.com/",
        referer = "https://www.douyin.com/",
        anonymousFirst = false,
    ),
    XIAOHONGSHU(
        wireValue = "xiaohongshu",
        displayName = "小红书",
        homeUrl = "https://www.xiaohongshu.com/",
        loginUrl = "https://www.xiaohongshu.com/login",
        referer = "https://www.xiaohongshu.com/",
        anonymousFirst = true,
    ),
    ZHIHU(
        wireValue = "zhihu",
        displayName = "知乎",
        homeUrl = "https://www.zhihu.com/",
        loginUrl = "https://www.zhihu.com/signin?next=%2F",
        referer = "https://www.zhihu.com/",
        anonymousFirst = true,
    ),
    X(
        wireValue = "x",
        displayName = "X",
        homeUrl = "https://x.com/",
        loginUrl = "https://x.com/i/flow/login",
        referer = "https://x.com/",
        anonymousFirst = true,
    ),
    INSTAGRAM(
        wireValue = "instagram",
        displayName = "Instagram",
        homeUrl = "https://www.instagram.com/",
        loginUrl = "https://www.instagram.com/accounts/login/",
        referer = "https://www.instagram.com/",
        anonymousFirst = true,
    ),
    BILIBILI(
        wireValue = "bilibili",
        displayName = "B站",
        homeUrl = "https://www.bilibili.com/",
        loginUrl = "https://passport.bilibili.com/h5-app/passport/login",
        referer = "https://www.bilibili.com/",
        anonymousFirst = true,
    );

    fun matchesHost(host: String): Boolean = when (this) {
        DOUYIN -> host == "douyin.com" || host.endsWith(".douyin.com") ||
            host == "iesdouyin.com" || host.endsWith(".iesdouyin.com")
        XIAOHONGSHU -> isMainlandXiaohongshuHost(host) || isRednoteHost(host) ||
            host == "xhslink.cn" || host.endsWith(".xhslink.cn") ||
            host == "xhslink.com" || host.endsWith(".xhslink.com")
        ZHIHU -> host == "zhihu.com" || host.endsWith(".zhihu.com")
        X -> host == "x.com" || host.endsWith(".x.com") ||
            host == "twitter.com" || host.endsWith(".twitter.com")
        INSTAGRAM -> host == "instagram.com" || host.endsWith(".instagram.com")
        BILIBILI -> host in setOf(
            "bilibili.com", "www.bilibili.com", "m.bilibili.com", "b23.tv",
            "passport.bilibili.com", "space.bilibili.com", "live.bilibili.com", "t.bilibili.com",
        )
    }

    companion object {
        fun fromWire(value: String): SourcePlatform = entries.firstOrNull {
            it.wireValue.equals(value, ignoreCase = true)
        } ?: DOUYIN

        fun fromUrl(url: String): SourcePlatform? {
            val host = runCatching { URI(url).host.orEmpty().lowercase() }.getOrDefault("")
            return entries.firstOrNull { it.matchesHost(host) }
        }
    }
}

internal data class SupportedSource(
    val platform: SourcePlatform,
    val url: String,
)

internal fun extractSupportedSource(text: String): SupportedSource? = WEB_URL.findAll(text)
    .map { it.value.trimEnd(*TRAILING_URL_PUNCTUATION) }
    .mapNotNull { url -> SourcePlatform.fromUrl(url)?.let { SupportedSource(it, url) } }
    .firstOrNull() ?: text.trim().takeIf { BILIBILI_BARE_ID.matches(it) }?.let {
        SupportedSource(SourcePlatform.BILIBILI, "https://www.bilibili.com/video/$it")
    }

private val BILIBILI_BARE_ID = Regex("BV[A-Za-z0-9]{10}|[aA][vV][1-9][0-9]{0,18}")

internal fun isPlatformPage(url: String, platform: SourcePlatform): Boolean =
    SourcePlatform.fromUrl(url) == platform

internal enum class WebNavigationTarget {
    WEB,
    EXTERNAL_APP,
    BLOCKED,
}

internal fun classifyWebNavigation(url: String): WebNavigationTarget {
    val scheme = runCatching { URI(url).scheme.orEmpty().lowercase() }.getOrDefault("")
    return when (scheme) {
        "http", "https", "about", "data", "blob" -> WebNavigationTarget.WEB
        "", "javascript", "file", "content" -> WebNavigationTarget.BLOCKED
        else -> WebNavigationTarget.EXTERNAL_APP
    }
}

internal fun upgradePlatformCleartextUrl(url: String, platform: SourcePlatform): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (!uri.scheme.equals("http", ignoreCase = true) || !platform.matchesHost(uri.host.orEmpty())) {
        return null
    }
    return runCatching {
        val securePort = if (uri.port == 80) -1 else uri.port
        URI("https", uri.userInfo, uri.host, securePort, uri.path, uri.query, uri.fragment).toString()
    }.getOrNull()
}

private val WEB_URL = Regex(
    "https?://[^\\s，。；：！？）】》]+",
    RegexOption.IGNORE_CASE,
)
private val TRAILING_URL_PUNCTUATION = charArrayOf(
    '.', ',', ';', ':', '!', '?', ')', ']', '}',
    '。', '，', '；', '：', '！', '？', '）', '】', '》',
)
