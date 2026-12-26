package com.local.multiplatformdownloader.platform.xiaohongshu

import com.local.multiplatformdownloader.core.network.stableDistinct

import com.local.multiplatformdownloader.core.model.DocumentAssetKind
import com.local.multiplatformdownloader.core.model.MediaKind
import com.local.multiplatformdownloader.core.model.MediaVariant
import com.local.multiplatformdownloader.core.model.ParseResult
import com.local.multiplatformdownloader.core.model.ParserAttempt
import com.local.multiplatformdownloader.core.model.SourcePlatform
import com.local.multiplatformdownloader.core.model.isMainlandXiaohongshuHost
import com.local.multiplatformdownloader.core.model.RednoteCookies
import com.local.multiplatformdownloader.core.model.isRednoteHost
import com.local.multiplatformdownloader.core.model.isRednoteLoginUrl
import com.local.multiplatformdownloader.core.model.WebPageSnapshot
import com.local.multiplatformdownloader.platform.zhihu.ZhihuWebSnapshotExtractor
import com.local.multiplatformdownloader.core.model.extractSupportedSource
import com.local.multiplatformdownloader.core.network.ParserHttpClient
import com.local.multiplatformdownloader.core.network.ParserHttpResponse
import com.local.multiplatformdownloader.core.network.ParserHttpStatusException
import com.local.multiplatformdownloader.platform.bilibili.BilibiliPlatformParser
import com.local.multiplatformdownloader.platform.douyin.ABogusSigner
import com.local.multiplatformdownloader.platform.douyin.DouyinFallbackExtractor
import com.local.multiplatformdownloader.platform.douyin.DouyinMediaNormalizer
import com.local.multiplatformdownloader.platform.instagram.InstagramPlatformParser
import com.local.multiplatformdownloader.platform.x.XPlatformParser
import com.local.multiplatformdownloader.platform.xiaohongshu.XiaohongshuMediaParser
import com.local.multiplatformdownloader.platform.zhihu.ResolvedZhihuSource
import com.local.multiplatformdownloader.platform.zhihu.ZhihuContentType
import com.local.multiplatformdownloader.platform.zhihu.ZhihuMediaParser
import com.local.multiplatformdownloader.platform.zhihu.ZhihuPageStateExtractor
import com.local.multiplatformdownloader.platform.zhihu.ZhihuQuestionParser
import com.local.multiplatformdownloader.platform.zhihu.ZhihuSourceResolver

import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import com.local.multiplatformdownloader.platform.common.MediaSizeHydrator
import com.local.multiplatformdownloader.platform.common.PlatformParseException
import com.local.multiplatformdownloader.platform.common.PlatformParser
import com.local.multiplatformdownloader.platform.common.parseFailure

internal class XiaohongshuPlatformParser @Inject constructor(
    private val httpClient: ParserHttpClient,
) : PlatformParser {
    override val platform = SourcePlatform.XIAOHONGSHU

    override fun parse(
        shareText: String,
        cookieHeader: String,
        pageSnapshot: WebPageSnapshot?,
    ): ParseResult = parseWithRednoteCookies(shareText, cookieHeader, pageSnapshot, RednoteCookies())

    internal fun parseWithRednoteCookies(
        shareText: String,
        cookieHeader: String,
        pageSnapshot: WebPageSnapshot?,
        rednoteCookies: RednoteCookies,
    ): ParseResult {
        var resolvedCanonicalUrl = ""
        var resolvedNoteId = ""
        return try {
            val sourceUrl = XiaohongshuMediaParser.extractShareUrl(shareText)
            var response: ParserHttpResponse? = null
            var canonicalUrl = pageSnapshot?.finalUrl.orEmpty()
            if (isRednoteLoginUrl(canonicalUrl)) throw rednoteLoginRequired()
            var state = pageSnapshot?.takeIf { snapshot ->
                SourcePlatform.XIAOHONGSHU.matchesHost(
                    runCatching { java.net.URI(snapshot.finalUrl).host.orEmpty() }.getOrDefault(""),
                )
            }?.initialData?.let(XiaohongshuMediaParser::parseStatePayload)
            if (state == null) {
                response = requestPage(sourceUrl, cookieHeader, rednoteCookies = rednoteCookies)
                canonicalUrl = response.finalUrl
                XiaohongshuMediaParser.redirectTarget(canonicalUrl).takeIf(String::isNotBlank)?.let { target ->
                    response = requestPage(target, cookieHeader, rednoteCookies = rednoteCookies)
                    canonicalUrl = response.finalUrl
                }
            }
            resolvedCanonicalUrl = canonicalUrl
            // 登入頁面冇作品 ID；先辨認登入要求，唔好誤報為短網址解析失敗。
            if (isRednoteLoginUrl(canonicalUrl)) throw rednoteLoginRequired()
            val noteId = XiaohongshuMediaParser.noteIdFromUrl(canonicalUrl)
                .ifBlank { XiaohongshuMediaParser.noteIdFromUrl(sourceUrl) }
            resolvedNoteId = noteId
            if (noteId.isBlank()) {
                val finalLocation = runCatching {
                    java.net.URI(canonicalUrl).let { uri ->
                        uri.host.orEmpty() + uri.path.orEmpty()
                    }
                }.getOrDefault("").ifBlank { "未知页面" }
                throw PlatformParseException(
                    "URL_RESOLVE_FAILED",
                    "短链接已打开，但没有识别到小红书笔记 ID（最终落点：$finalLocation）",
                )
            }
            val pageBody = response?.body.orEmpty()
            val unavailable = UNAVAILABLE.find(pageBody)?.value
            if (unavailable != null) {
                throw PlatformParseException("CONTENT_UNAVAILABLE", "小红书笔记$unavailable")
            }
            if ("/login" in canonicalUrl || "登录后查看" in pageBody) {
                if (isRednoteHost(URI(canonicalUrl).host.orEmpty().lowercase())) throw rednoteLoginRequired()
                throw PlatformParseException("LOGIN_REQUIRED", "请返回首页点击小红书登录状态")
            }
            state = state ?: XiaohongshuMediaParser.extractInitialState(pageBody)
            val match = state?.let { XiaohongshuMediaParser.findTargetNoteWithStrategy(it, noteId) }
                ?: XiaohongshuMediaParser.findTargetNoteInPage(pageBody, noteId)
                ?: throw PlatformParseException("DETAIL_EMPTY", "页面状态中没有匹配目标笔记")
            val note = match.note
            val normalized = XiaohongshuMediaParser.normalizeNote(note, noteId, canonicalUrl)
            val enriched = if (normalized.authorAccountId.isNotBlank()) normalized else {
                normalized.copy(
                    authorAccountId = fetchPublicAccountId(note, canonicalUrl, cookieHeader, rednoteCookies),
                )
            }
            enriched.copy(
                variants = MediaSizeHydrator.hydrate(
                    variants = enriched.variants,
                    probe = { urls -> probeVariantSize(urls) },
                ),
                parserAttempts = listOf(
                    ParserAttempt(
                        strategy = if (pageSnapshot != null) "webview_snapshot/${match.strategy}" else match.strategy,
                        selected = true,
                        statusCode = response?.statusCode ?: 200,
                    ),
                ),
            )
        } catch (error: PlatformParseException) {
            parseFailure(platform, error.code, error.message.orEmpty()).copy(
                canonicalUrl = resolvedCanonicalUrl,
                contentId = resolvedNoteId,
                parserAttempts = if (error.statusCode > 0) listOf(
                    ParserAttempt(strategy = "page_request", selected = false, statusCode = error.statusCode, errorCode = error.code),
                ) else emptyList(),
            )
        } catch (error: ParserHttpStatusException) {
            parseFailure(
                platform,
                if (error.statusCode in listOf(401, 403, 429)) "AUTH_OR_RISK" else "HTTP_ERROR",
                "小红书详情请求失败（HTTP ${error.statusCode}）",
            ).copy(
                canonicalUrl = resolvedCanonicalUrl,
                contentId = resolvedNoteId,
                parserAttempts = listOf(
                    ParserAttempt(
                        strategy = "page_request",
                        selected = false,
                        statusCode = error.statusCode,
                        errorCode = if (error.statusCode in listOf(401, 403, 429)) {
                            "AUTH_OR_RISK"
                        } else "HTTP_ERROR",
                    ),
                ),
            )
        } catch (error: IOException) {
            val timeout = !Thread.currentThread().isInterrupted &&
                (error is SocketTimeoutException || error is InterruptedIOException &&
                    error.message.orEmpty().contains("timeout", ignoreCase = true))
            if (timeout) {
                parseFailure(platform, "NETWORK_TIMEOUT", "RedNote / Xiaohongshu took too long to respond. Please try again later.")
            } else if (error is InterruptedIOException) {
                parseFailure(platform, "NETWORK", "Network request was interrupted. Please check your connection.")
            } else {
                parseFailure(platform, "NETWORK", "网络请求失败：${error.javaClass.simpleName}")
            }
        } catch (error: Exception) {
            parseFailure(platform, "PARSE_FAILED", error.message ?: error.javaClass.simpleName)
        }
    }

    private fun rednoteLoginRequired() = PlatformParseException(
        "REDNOTE_LOGIN_REQUIRED", "RedNote requires you to sign in. Sign in to the official website, then try this post again.",
    )

    private fun requestPage(
        url: String,
        cookieHeader: String,
        referer: String? = null,
        timeoutSeconds: Long = 25,
        rednoteCookies: RednoteCookies = RednoteCookies(),
    ): ParserHttpResponse {
        var currentUrl = securePageUrl(url)
        val redirects = mutableListOf<String>()
        repeat(MAX_PAGE_REDIRECTS + 1) { hop ->
            if (isRednoteLoginUrl(currentUrl)) throw rednoteLoginRequired()
            // 每次跳轉重新按主機分配憑證，唔會傳畀短網址、CDN 或另一地區嘅網站。
            val requestHost = URI(currentUrl).host.orEmpty().lowercase()
            val scopedCookie = if (isMainlandXiaohongshuHost(requestHost)) cookieHeader
                else rednoteCookies.forHost(requestHost)
            val pageHome = XiaohongshuMediaParser.homeUrlFor(currentUrl)
            val response = httpClient.getWithoutRedirects(
                currentUrl,
                headers = mapOf(
                    "User-Agent" to XiaohongshuMediaParser.USER_AGENT,
                    "Referer" to (referer?.takeIf { XiaohongshuMediaParser.homeUrlFor(it) == pageHome } ?: pageHome),
                    "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                    "Accept-Language" to "zh-CN,zh;q=0.9",
                ),
                cookieHeader = scopedCookie,
                timeoutSeconds = timeoutSeconds,
            )
            if (response.statusCode !in REDIRECT_STATUS_CODES) {
                if (isRednoteHost(requestHost)) {
                    if (response.statusCode == 401) throw rednoteLoginRequired()
                    if (response.statusCode in setOf(403, 429)) throw PlatformParseException(
                        "REDNOTE_ACCESS_DENIED", "RedNote denied this request. Please try again later or use the official app.",
                        response.statusCode,
                    )
                }
                if (response.statusCode !in 200..299) throw ParserHttpStatusException(response.statusCode)
                return response.copy(finalUrl = currentUrl, redirectUrls = redirects.toList())
            }
            if (hop == MAX_PAGE_REDIRECTS) {
                throw PlatformParseException("TOO_MANY_REDIRECTS", "小红书页面重定向次数过多")
            }
            val location = response.headers.entries.firstOrNull {
                it.key.equals("Location", ignoreCase = true)
            }?.value.orEmpty()
            if (location.isBlank()) throw ParserHttpStatusException(response.statusCode)
            redirects += currentUrl
            currentUrl = securePageUrl(URI(currentUrl).resolve(location).toString())
        }
        throw PlatformParseException("TOO_MANY_REDIRECTS", "小红书页面重定向次数过多")
    }

    /**
     * XHS occasionally emits an http redirect even when the shared link starts on https.
     * Android correctly blocks that cleartext hop, so upgrade only verified XHS hosts and
     * reject every external redirect before cookies can be attached to it.
     */
    private fun securePageUrl(rawUrl: String): String {
        val uri = runCatching { URI(rawUrl) }.getOrElse {
            throw PlatformParseException("URL_RESOLVE_FAILED", "小红书返回了无效跳转地址")
        }
        val host = uri.host.orEmpty().lowercase()
        if (uri.userInfo != null || uri.port !in setOf(-1, 80, 443) ||
            (uri.scheme.equals("https", true) && uri.port == 80) || !SourcePlatform.XIAOHONGSHU.matchesHost(host)) {
            throw PlatformParseException("UNSAFE_REDIRECT", "小红书页面跳转到了非受信任域名")
        }
        return when (uri.scheme.orEmpty().lowercase()) {
            "https" -> uri.toString()
            // 原樣保留已編碼嘅查詢參數，避免 xsec_token 喺轉 HTTPS 時被改寫。
            "http" -> buildString {
                append("https://").append(host)
                if (uri.port != -1 && uri.port != 80) append(':').append(uri.port)
                append(uri.rawPath.orEmpty())
                uri.rawQuery?.let { append('?').append(it) }
                uri.rawFragment?.let { append('#').append(it) }
            }
            else -> throw PlatformParseException("UNSAFE_REDIRECT", "小红书页面返回了不安全的跳转协议")
        }
    }

    private fun fetchPublicAccountId(
        note: JSONObject,
        canonicalUrl: String,
        cookieHeader: String,
        rednoteCookies: RednoteCookies,
    ): String {
        val profileUrl = XiaohongshuMediaParser.authorProfileUrl(note, canonicalUrl)
        if (profileUrl.isBlank()) return ""
        if ("xsec_token=" !in profileUrl && cookieHeader.isBlank() && !rednoteCookies.hasAny) return ""
        return runCatching {
            // 作者頁面同樣逐次驗證跳轉，唔會自動將 Cookie 傳去其他域名。
            val response = requestPage(profileUrl, cookieHeader, canonicalUrl, timeoutSeconds = 8, rednoteCookies = rednoteCookies)
            if (response.statusCode !in 200..299) return@runCatching ""
            XiaohongshuMediaParser.profilePublicAccountId(response.body)
        }.getOrDefault("")
    }

    private fun probeVariantSize(urls: List<String>): Long {
        urls.take(2).forEach { url ->
            val size = runCatching {
                httpClient.probeContentLength(
                    url,
                    headers = mapOf(
                        "User-Agent" to XiaohongshuMediaParser.USER_AGENT,
                        "Referer" to XiaohongshuMediaParser.HOME_URL,
                    ),
                )
            }.getOrDefault(0L)
            if (size > 0) return size
        }
        return 0L
    }

    companion object {
        private val UNAVAILABLE = Regex("该笔记已被删除|笔记不存在|暂时无法浏览|无法浏览|无法查看|违规|私密")
        private val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)
        private const val MAX_PAGE_REDIRECTS = 8
    }
}
