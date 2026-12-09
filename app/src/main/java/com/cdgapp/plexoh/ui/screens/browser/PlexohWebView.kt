package com.cdgapp.plexoh.ui.screens.browser

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.data.shield.DomainUtils
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.contracts.StreamSnifferEngine
import com.cdgapp.plexoh.domain.model.BlockReason
import com.cdgapp.plexoh.domain.model.ShieldConfig
import com.cdgapp.plexoh.domain.model.UserAgentMode
import java.io.ByteArrayInputStream
import java.net.URISyntaxException

internal class WebPageState {
    @Volatile var currentUrl: String? = null
    @Volatile var currentHost: String? = null
    @Volatile var currentTitle: String? = null
    @Volatile var currentUserAgent: String? = null
}

class PlexohJavascriptBridge internal constructor(
    private val shieldFilterProvider: ShieldFilterProvider,
    private val streamSnifferEngine: StreamSnifferEngine,
    private val pageState: WebPageState,
    private val onShieldBlockedNotice: (BlockReason, String) -> Unit,
    private val onUrlChanged: (String) -> Unit
) {
    @JavascriptInterface
    fun onPopupBlocked(attemptedUrl: String?) {
        val target = attemptedUrl?.takeIf { it.isNotBlank() } ?: "window.open()"
        shieldFilterProvider.recordBlockedEvent(BlockReason.POPUP, target)
        onShieldBlockedNotice(BlockReason.POPUP, target)
    }

    @JavascriptInterface
    fun onBackgroundTabBlocked(attemptedUrl: String?) {
        val target = attemptedUrl?.takeIf { it.isNotBlank() } ?: "tab_oculto"
        shieldFilterProvider.recordBlockedEvent(BlockReason.BACKGROUND_TAB, target)
        onShieldBlockedNotice(BlockReason.BACKGROUND_TAB, target)
    }

    @JavascriptInterface
    fun onSpaUrlChanged(newUrl: String?) {
        if (!newUrl.isNullOrBlank() && newUrl != pageState.currentUrl) {
            pageState.currentUrl = newUrl
            pageState.currentHost = DomainUtils.extractHost(newUrl)
            onUrlChanged(newUrl)
            val lower = newUrl.lowercase()
            when {
                lower.contains("youtube.com/shorts/") ->
                    recordSocialPost(newUrl, pageState.currentTitle.orEmpty(), null, "YouTube")
                (lower.contains("instagram.com/") || lower.contains("instagr.am/")) &&
                    Regex("""/(reel|reels|p|tv)/""").containsMatchIn(lower) ->
                    recordSocialPost(newUrl, pageState.currentTitle.orEmpty(), null, "Instagram")
                (lower.contains("facebook.com/") || lower.contains("fb.watch/")) &&
                    Regex("""/(reel|reels|watch|videos|share)/|fb\.watch/""").containsMatchIn(lower) ->
                    recordSocialPost(newUrl, pageState.currentTitle.orEmpty(), null, "Facebook")
            }
        }
    }

    @JavascriptInterface
    fun onSocialPostViewed(url: String?, title: String?, author: String?, platform: String?) {
        val postUrl = url?.takeIf { it.isNotBlank() } ?: return
        val site = platform?.takeIf { it.isNotBlank() } ?: return
        title?.takeIf { it.isNotBlank() }?.let { pageState.currentTitle = it }
        recordSocialPost(postUrl, title ?: pageState.currentTitle.orEmpty(), author, site)
    }

    private fun recordSocialPost(url: String, title: String, author: String?, platform: String) {
        val headers = linkedMapOf<String, String>()
        pageState.currentUserAgent?.takeIf { it.isNotBlank() }?.let { headers["User-Agent"] = it }
        headers["Referer"] = url
        try {
            CookieManager.getInstance().getCookie(url)
                ?.takeIf { it.isNotBlank() }
                ?.let { headers["Cookie"] = it }
        } catch (_: SecurityException) {
            // Cookie access can be restricted by the WebView origin.
        }
        streamSnifferEngine.recordSocialPost(url, title, author, platform, headers)
    }
}

@Stable
class PlexohWebViewController {
    internal var webView: WebView? = null
    internal var pendingUserUrl: String? = null

    var canGoBack by mutableStateOf(false)
        internal set
    var canGoForward by mutableStateOf(false)
        internal set

    fun goBack() {
        webView?.takeIf { it.canGoBack() }?.goBack()
    }

    fun goForward() {
        webView?.takeIf { it.canGoForward() }?.goForward()
    }

    fun reload() {
        webView?.reload()
    }

    fun loadUrl(url: String) {
        pendingUserUrl = url
        webView?.loadUrl(url)
    }

    fun closeCurrentPage() {
        pendingUserUrl = null
        webView?.apply {
            stopLoading()
            loadUrl("about:blank")
            clearHistory()
        }
        canGoBack = false
        canGoForward = false
    }

    internal fun syncNavigationFlags() {
        val wv = webView ?: return
        canGoBack = wv.canGoBack()
        canGoForward = wv.canGoForward()
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PlexohWebView(
    targetUrl: String,
    loadNonce: Int,
    savedStateBundle: Bundle?,
    onSaveState: (Bundle) -> Unit,
    controller: PlexohWebViewController,
    shieldFilterProvider: ShieldFilterProvider,
    streamSnifferEngine: StreamSnifferEngine,
    shieldConfig: ShieldConfig,
    userAgentMode: UserAgentMode,
    isIncognito: Boolean = false,
    onUrlChanged: (String) -> Unit,
    onTitleChanged: (String) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onShieldBlockedNotice: (BlockReason, String) -> Unit,
    onHttpErrorReceived: (Int, String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val latestConfig = remember { mutableStateOf(shieldConfig) }
    latestConfig.value = shieldConfig

    val pageState = remember { WebPageState() }
    val jsBridge = remember(
        shieldFilterProvider,
        streamSnifferEngine,
        onShieldBlockedNotice,
        onUrlChanged
    ) {
        PlexohJavascriptBridge(
            shieldFilterProvider = shieldFilterProvider,
            streamSnifferEngine = streamSnifferEngine,
            pageState = pageState,
            onShieldBlockedNotice = onShieldBlockedNotice,
            onUrlChanged = onUrlChanged
        )
    }

    LaunchedEffect(shieldConfig) {
        controller.webView?.evaluateJavascript(
            buildFlagSyncScript(shieldConfig),
            null
        )
    }

    LaunchedEffect(userAgentMode) {
        controller.webView?.let { wv ->
            val ua = resolveUserAgent(
                userAgentMode,
                WebSettings.getDefaultUserAgent(wv.context),
                wv.url
            )
            if (wv.settings.userAgentString != ua) {
                wv.settings.userAgentString = ua
                pageState.currentUserAgent = ua
                if (wv.url != null && wv.url != "about:blank") {
                    wv.reload()
                }
            }
        }
    }

    val lastHandledNonce = remember { mutableStateOf(0) }

    LaunchedEffect(loadNonce) {
        if (targetUrl.isNotBlank() && loadNonce > 0 && loadNonce != lastHandledNonce.value) {
            lastHandledNonce.value = loadNonce
            controller.webView?.let { wv ->
                val ua = resolveUserAgent(
                    userAgentMode,
                    WebSettings.getDefaultUserAgent(wv.context),
                    targetUrl
                )
                wv.settings.userAgentString = ua
                pageState.currentUserAgent = ua
            }
            controller.loadUrl(targetUrl)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            controller.webView?.let { wv ->
                if (!isIncognito) {
                    val bundle = Bundle()
                    wv.saveState(bundle)
                    if (!bundle.isEmpty) {
                        onSaveState(bundle)
                    }
                } else {
                    wv.clearHistory()
                    wv.clearFormData()
                    wv.clearCache(false)
                }
                wv.stopLoading()
                wv.removeJavascriptInterface("PlexohShieldBridge")
                wv.destroy()
            }
            controller.webView = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )

                val defaultUa = WebSettings.getDefaultUserAgent(ctx)
                val resolvedUa = resolveUserAgent(userAgentMode, defaultUa, targetUrl)
                pageState.currentUserAgent = resolvedUa

                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = !isIncognito
                    databaseEnabled = !isIncognito
                    setSupportMultipleWindows(true)
                    javaScriptCanOpenWindowsAutomatically = false
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    builtInZoomControls = true
                    displayZoomControls = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    cacheMode = if (isIncognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
                    userAgentString = resolvedUa
                }

                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                addJavascriptInterface(jsBridge, "PlexohShieldBridge")

                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        val safeUrl = url.orEmpty()
                        pageState.currentUrl = safeUrl
                        pageState.currentHost = DomainUtils.extractHost(safeUrl)
                        onUrlChanged(safeUrl)
                        controller.syncNavigationFlags()
                        view?.evaluateJavascript(buildAntiPopupScript(latestConfig.value), null)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        controller.syncNavigationFlags()
                        view?.evaluateJavascript(buildAntiPopupScript(latestConfig.value), null)
                        view?.evaluateJavascript(buildSpaObserverScript(), null)
                        view?.evaluateJavascript(buildSocialPostObserverScript(), null)
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: android.webkit.WebResourceError?
                    ) {
                        super.onReceivedError(view, request, error)
                        if (request?.isForMainFrame == true) {
                            DiagnosticLogger.record(
                                "WebView",
                                "Error de carga (${error?.errorCode ?: -1}) en ${request.url}: ${error?.description ?: "desconocido"}"
                            )
                        }
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?
                    ) {
                        super.onReceivedHttpError(view, request, errorResponse)
                        if (request?.isForMainFrame == true && errorResponse != null) {
                            onHttpErrorReceived(errorResponse.statusCode, request.url.toString())
                        }
                    }

                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: RenderProcessGoneDetail?
                    ): Boolean {
                        val didCrash = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                            detail?.didCrash() == true
                        DiagnosticLogger.record(
                            "WebView",
                            "El proceso de renderizado terminó (crash=$didCrash)"
                        )
                        return true
                    }

                    override fun doUpdateVisitedHistory(
                        view: WebView?,
                        url: String?,
                        isReload: Boolean
                    ) {
                        super.doUpdateVisitedHistory(view, url, isReload)
                        controller.syncNavigationFlags()
                    }

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val reqUrl = request?.url?.toString() ?: return null
                        val scheme = request.url.scheme?.lowercase()
                        if (scheme != "http" && scheme != "https") {
                            return null
                        }

                        val pageHost = pageState.currentHost
                        val reqHost = DomainUtils.extractHost(reqUrl)
                        val isThirdParty = pageHost != null && reqHost != null &&
                            DomainUtils.registrableDomain(pageHost) != DomainUtils.registrableDomain(reqHost)

                        // 1. AD-BLOCK
                        if (latestConfig.value.blockAds) {
                            val evaluation = shieldFilterProvider.evaluateRequest(
                                url = reqUrl,
                                pageHost = pageHost,
                                isThirdParty = isThirdParty
                            )
                            if (evaluation.shouldBlock) {
                                shieldFilterProvider.recordBlockedEvent(evaluation.reason, reqUrl)
                                return WebResourceResponse(
                                    "text/plain",
                                    "utf-8",
                                    ByteArrayInputStream(ByteArray(0))
                                )
                            }
                        }

                        // 2. Pre-filter static assets before CookieManager IPC & Sniffer
                        val reqPath = request.url.encodedPath?.lowercase().orEmpty()
                        if (isStaticAssetPath(reqPath) || isSocialInternalCdn(reqUrl, pageState.currentUrl)) {
                            return super.shouldInterceptRequest(view, request)
                        }

                        // 3. STREAM SNIFFER (Parallel, enriched with Referer, User-Agent, and Cookie)
                        val enrichedHeaders =
                            LinkedHashMap<String, String>(request.requestHeaders ?: emptyMap())
                        pageState.currentUrl?.takeIf { it.isNotBlank() && it != "about:blank" }?.let { ref ->
                            enrichedHeaders.putIfAbsent("Referer", ref)
                        }
                        pageState.currentUserAgent?.takeIf { it.isNotBlank() }?.let { ua ->
                            enrichedHeaders.putIfAbsent("User-Agent", ua)
                        }
                        try {
                            CookieManager.getInstance().getCookie(reqUrl)
                                ?.takeIf { it.isNotBlank() }
                                ?.let { cookie -> enrichedHeaders.putIfAbsent("Cookie", cookie) }
                        } catch (_: SecurityException) {
                            // Ignore cookie access errors on restricted origins
                        }

                        streamSnifferEngine.inspectNetworkRequest(
                            url = reqUrl,
                            mimeType = enrichedHeaders["Content-Type"]
                                ?: enrichedHeaders["content-type"],
                            headers = enrichedHeaders,
                            sourceTitle = pageState.currentTitle
                        )

                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val req = request ?: return false
                        if (!req.isForMainFrame) return false

                        val nextUrl = req.url.toString()
                        val scheme = req.url.scheme?.lowercase().orEmpty()
                        val config = latestConfig.value
                        if (scheme == "http" || scheme == "https") {
                            val webContext = view?.context ?: controller.webView?.context ?: return false
                            val desiredUserAgent = resolveUserAgent(
                                userAgentMode,
                                WebSettings.getDefaultUserAgent(webContext),
                                nextUrl
                            )
                            if (view?.settings?.userAgentString != desiredUserAgent) {
                                view?.settings?.userAgentString = desiredUserAgent
                                pageState.currentUserAgent = desiredUserAgent
                            }
                        }

                        if (shieldFilterProvider.consumeTemporaryRedirectIfAllowed(nextUrl)) {
                            return false
                        }

                        val pendingBar = controller.pendingUserUrl
                        if (pendingBar != null &&
                            DomainUtils.extractHost(pendingBar) == DomainUtils.extractHost(nextUrl)
                        ) {
                            return false
                        }

                        if (scheme != "http" && scheme != "https" && scheme != "about") {
                            if (config.blockClickRedirects) {
                                shieldFilterProvider.recordBlockedEvent(BlockReason.CLICK_REDIRECT, nextUrl)
                                onShieldBlockedNotice(BlockReason.CLICK_REDIRECT, nextUrl)
                                return true
                            }
                            try {
                                val intent = if (scheme == "intent") {
                                    Intent.parseUri(nextUrl, Intent.URI_INTENT_SCHEME)
                                } else {
                                    Intent(Intent.ACTION_VIEW, req.url)
                                }
                                view?.context?.startActivity(intent)
                            } catch (_: ActivityNotFoundException) {
                                // Ignore unhandled external schemes
                            } catch (_: URISyntaxException) {
                                // Ignore malformed intent URIs
                            }
                            return true
                        }

                        if (config.blockClickRedirects) {
                            val currentRoot = DomainUtils.registrableDomain(pageState.currentHost)
                            val targetRoot = DomainUtils.registrableDomain(DomainUtils.extractHost(nextUrl))
                            val isCrossDomain = currentRoot != null && targetRoot != null && currentRoot != targetRoot
                            val matchesBlacklist = shieldFilterProvider.evaluateRedirect(
                                sourceUrl = pageState.currentUrl.orEmpty(),
                                targetUrl = nextUrl,
                                hasUserGesture = req.hasGesture()
                            )

                            if (matchesBlacklist || (isCrossDomain && (req.isRedirect || !req.hasGesture()))) {
                                shieldFilterProvider.recordBlockedEvent(BlockReason.CLICK_REDIRECT, nextUrl)
                                onShieldBlockedNotice(BlockReason.CLICK_REDIRECT, nextUrl)
                                return true
                            }
                        }

                        return false
                    }
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        onProgressChanged(newProgress)
                    }

                    override fun onReceivedTitle(view: WebView?, title: String?) {
                        pageState.currentTitle = title
                        onTitleChanged(title.orEmpty())
                    }

                    override fun onCreateWindow(
                        view: WebView?,
                        isDialog: Boolean,
                        isUserGesture: Boolean,
                        resultMsg: Message?
                    ): Boolean {
                        if (resultMsg == null) return false

                        val config = latestConfig.value
                        if (config.blockPopups || (!isUserGesture && config.blockBackgroundTabs)) {
                            shieldFilterProvider.recordBlockedEvent(
                                if (isUserGesture) BlockReason.POPUP else BlockReason.BACKGROUND_TAB,
                                "window.open()"
                            )
                            onShieldBlockedNotice(
                                if (isUserGesture) BlockReason.POPUP else BlockReason.BACKGROUND_TAB,
                                "Ventana bloqueada"
                            )
                            return false
                        }

                        val ctx = view?.context ?: return false
                        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                        var tempDestroyed = false
                        val tempWebView = WebView(ctx).apply {
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    wv: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val urlToOpen = request?.url?.toString()
                                    if (!urlToOpen.isNullOrBlank()) {
                                        view?.loadUrl(urlToOpen)
                                    }
                                    if (!tempDestroyed) {
                                        tempDestroyed = true
                                        wv?.stopLoading()
                                        wv?.destroy()
                                    }
                                    return true
                                }
                            }
                        }
                        tempWebView.postDelayed({
                            if (!tempDestroyed) {
                                tempDestroyed = true
                                tempWebView.stopLoading()
                                tempWebView.destroy()
                            }
                        }, 10_000L)
                        transport.webView = tempWebView
                        resultMsg.sendToTarget()
                        return true
                    }
                }

                controller.webView = this
                if (savedStateBundle != null && !savedStateBundle.isEmpty) {
                    restoreState(savedStateBundle)
                    lastHandledNonce.value = loadNonce
                    controller.syncNavigationFlags()
                } else if (targetUrl.isNotBlank()) {
                    lastHandledNonce.value = loadNonce
                    controller.loadUrl(targetUrl)
                }
            }
        }
    )
}

private fun resolveUserAgent(
    mode: UserAgentMode,
    defaultMobileUa: String,
    targetUrl: String? = null
): String = when (mode) {
    UserAgentMode.MOBILE -> if (isYouTubeShortUrl(targetUrl)) {
        defaultMobileUa.replace("; wv", "").replace(" Version/4.0", "")
    } else {
        defaultMobileUa
    }
    UserAgentMode.DESKTOP ->
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
}

private fun isYouTubeShortUrl(url: String?): Boolean =
    url?.contains("youtube.com/shorts/", ignoreCase = true) == true

private fun isStaticAssetPath(path: String): Boolean =
    STATIC_ASSET_EXTENSIONS.any { ext -> path.endsWith(ext) }

private val STATIC_ASSET_EXTENSIONS = listOf(
    ".css", ".js", ".mjs", ".map",
    ".png", ".jpg", ".jpeg", ".webp", ".gif", ".svg", ".ico", ".avif",
    ".woff", ".woff2", ".ttf", ".otf", ".eot"
)

private fun isSocialInternalCdn(resourceUrl: String, pageUrl: String?): Boolean {
    val pageHost = runCatching { java.net.URI(pageUrl).host?.lowercase() }.getOrNull().orEmpty()
    val resourceHost = runCatching { java.net.URI(resourceUrl).host?.lowercase() }.getOrNull().orEmpty()
    val isSocialPage = listOf("youtube.com", "youtu.be", "instagram.com", "facebook.com", "fb.watch")
        .any { pageHost == it || pageHost.endsWith(".$it") }
    if (!isSocialPage) return false
    return listOf("googlevideo.com", "fbcdn.net", "cdninstagram.com").any {
        resourceHost == it || resourceHost.endsWith(".$it")
    }
}

private fun buildFlagSyncScript(config: ShieldConfig): String = """
    (function() {
        window.__plexohBlockPopups = ${config.blockPopups};
        window.__plexohBlockBgTabs = ${config.blockBackgroundTabs};
    })();
""".trimIndent()

private fun buildSpaObserverScript(): String = """
    (function() {
        if (window.__plexohSpaObserverActive) return;
        window.__plexohSpaObserverActive = true;
        var lastHref = window.location.href;
        function notifyUrlChanged() {
            if (lastHref === window.location.href) return;
            lastHref = window.location.href;
            if (window.PlexohShieldBridge) {
                window.PlexohShieldBridge.onSpaUrlChanged(lastHref);
            }
        }
        ['pushState', 'replaceState'].forEach(function(method) {
            var original = window.history[method];
            window.history[method] = function() {
                var result = original.apply(this, arguments);
                notifyUrlChanged();
                return result;
            };
        });
        window.addEventListener('popstate', notifyUrlChanged);
        window.addEventListener('hashchange', notifyUrlChanged);
        window.addEventListener('yt-navigate-finish', notifyUrlChanged);
    })();
""".trimIndent()

private fun buildSocialPostObserverScript(): String = """
    (function() {
        if (window.__plexohSocialCollectorActive) return;
        window.__plexohSocialCollectorActive = true;

        function platformForHost(host) {
            host = (host || '').toLowerCase();
            if (host === 'youtube.com' || host.endsWith('.youtube.com') || host === 'youtu.be') return 'YouTube';
            if (host === 'instagram.com' || host.endsWith('.instagram.com')) return 'Instagram';
            if (host === 'facebook.com' || host.endsWith('.facebook.com') || host === 'fb.watch') return 'Facebook';
            if (host === 'tiktok.com' || host.endsWith('.tiktok.com')) return 'TikTok';
            return '';
        }

        function cleanPostUrl(raw, platform) {
            try {
                var url = new URL(raw, window.location.href);
                var path = url.pathname;
                var valid = false;
                if (platform === 'YouTube') {
                    if (url.hostname === 'youtu.be') valid = path.length > 1;
                    else if (/\/shorts\/[^/]+/i.test(path)) valid = true;
                    else if (/\/watch$/i.test(path) && url.searchParams.has('v')) valid = true;
                    if (valid && /\/watch$/i.test(path)) {
                        return 'https://www.youtube.com/watch?v=' + encodeURIComponent(url.searchParams.get('v'));
                    }
                } else if (platform === 'Instagram') {
                    valid = /\/(reel|reels|p|tv)\/[^/]+/i.test(path);
                } else if (platform === 'Facebook') {
                    valid = (url.hostname === 'fb.watch' && path.length > 1) ||
                        /\/(reel|reels|videos|posts|watch|share\/[rv]|share)\/[^/]+/i.test(path) ||
                        (/\/watch$/i.test(path) && url.searchParams.has('v')) ||
                        (/\/story\.php$/i.test(path) && url.searchParams.has('story_fbid'));
                } else if (platform === 'TikTok') {
                    valid = /\/video\/\d+/i.test(path) || /^\/t\/[^/]+/i.test(path);
                }
                if (!valid) return '';
                url.hash = '';
                ['fqnt', 'mibextid', 'rdid', 'share_url', 'ref', 'ref_src', 's', 'app', '__tn__', 'fbclid', 'igsh', 'igshid', 'feature', 'si', 'range', 'bytestart', 'byteend', '__cft__'].forEach(function(key) {
                    url.searchParams.delete(key);
                });
                Array.from(url.searchParams.keys()).forEach(function(key) {
                    if (key.toLowerCase().startsWith('utm_') || key.toLowerCase().startsWith('__cft__')) {
                        url.searchParams.delete(key);
                    }
                });
                return url.origin + url.pathname + (url.searchParams.toString() ? '?' + url.searchParams.toString() : '');
            } catch (e) {
                return '';
            }
        }

        function usefulText(value, maxLength) {
            value = (value || '').replace(/\s+/g, ' ').trim();
            if (!value || value.length > maxLength) return '';
            if (/^(facebook|instagram|youtube|tiktok)(\s+\d+)?$/i.test(value)) return '';
            if (/^video by /i.test(value)) return '';
            return value;
        }

        function titleFor(article, platform) {
            var meta = document.querySelector('meta[property="og:title"]');
            var candidates = [
                article && article.querySelector('h1,h2,[data-ad-preview="message"]') &&
                    article.querySelector('h1,h2,[data-ad-preview="message"]').innerText,
                document.querySelector('h1') && document.querySelector('h1').innerText,
                meta && meta.content,
                document.title
            ];
            for (var i = 0; i < candidates.length; i++) {
                var candidate = usefulText(candidates[i], 240);
                if (candidate) return candidate;
            }
            return platform;
        }

        function authorFor(article) {
            if (!article) return '';
            var anchors = Array.from(article.querySelectorAll('a[href]'));
            for (var i = 0; i < anchors.length; i++) {
                var text = usefulText(anchors[i].innerText || anchors[i].getAttribute('aria-label'), 80);
                if (text && !/^(like|comment|share|follow|more)$/i.test(text)) return text;
            }
            return '';
        }

        function send(rawUrl, article) {
            var platform = platformForHost(window.location.hostname);
            if (!platform || !window.PlexohShieldBridge) return;
            var canonical = cleanPostUrl(rawUrl, platform);
            if (!canonical) return;
            window.PlexohShieldBridge.onSocialPostViewed(
                canonical,
                titleFor(article, platform),
                authorFor(article),
                platform
            );
        }

        function collectVisiblePosts() {
            var platform = platformForHost(window.location.hostname);
            if (!platform) return;
            send(
                window.location.href,
                document.querySelector('article,[role="article"],ytd-watch-metadata,#shorts-container')
            );
            var selector = platform === 'Instagram'
                ? 'a[href*="/reel/"],a[href*="/reels/"],a[href*="/p/"],a[href*="/tv/"]'
                : platform === 'Facebook'
                    ? 'a[href*="/reel/"],a[href*="/reels/"],a[href*="/videos/"],a[href*="/posts/"],a[href*="/watch/"],a[href*="/share/"]'
                    : platform === 'YouTube'
                        ? 'a#video-title[href],a[href*="/shorts/"]'
                        : 'a[href*="/video/"],a[href^="/t/"]';
            var links = document.querySelectorAll(selector);
            var count = 0;
            for (var i = 0; i < links.length && count < 30; i++) {
                var link = links[i];
                var rect = link.getBoundingClientRect();
                if (rect.bottom < 0 || rect.top > window.innerHeight) continue;
                var article = link.closest('article,[role="article"],ytd-rich-item-renderer,ytd-reel-item-renderer') || link;
                send(link.href, article);
                count++;
            }
        }

        var timer = null;
        function scheduleCollection() {
            if (timer !== null) return;
            timer = window.setTimeout(function() {
                timer = null;
                collectVisiblePosts();
            }, 500);
        }
        window.addEventListener('scroll', scheduleCollection, { passive: true, capture: true });
        document.addEventListener('scroll', scheduleCollection, { passive: true, capture: true });
        window.addEventListener('yt-navigate-finish', scheduleCollection);
        new MutationObserver(scheduleCollection).observe(document.documentElement, { subtree: true, childList: true });
        scheduleCollection();
    })();
""".trimIndent()

private fun buildAntiPopupScript(config: ShieldConfig): String = """
    (function() {
        window.__plexohBlockPopups = ${config.blockPopups};
        window.__plexohBlockBgTabs = ${config.blockBackgroundTabs};
        if (window.__plexohShieldInstalled) return;
        window.__plexohShieldInstalled = true;

        var originalOpen = window.open;
        window.open = function(url, target, features) {
            var hasActivation = navigator.userActivation ? navigator.userActivation.isActive : false;
            if (window.__plexohBlockPopups || (!hasActivation && window.__plexohBlockBgTabs)) {
                try {
                    if (window.PlexohShieldBridge) {
                        if (!hasActivation && window.__plexohBlockBgTabs) {
                            window.PlexohShieldBridge.onBackgroundTabBlocked(url ? String(url) : '');
                        } else {
                            window.PlexohShieldBridge.onPopupBlocked(url ? String(url) : '');
                        }
                    }
                } catch (e) {}
                return null;
            }
            return originalOpen ? originalOpen.apply(window, arguments) : null;
        };

        document.addEventListener('click', function(ev) {
            if (!window.__plexohBlockBgTabs) return;
            var anchor = ev.target && ev.target.closest ? ev.target.closest('a[target="_blank"]') : null;
            if (anchor && !ev.isTrusted) {
                ev.preventDefault();
                ev.stopPropagation();
                try {
                    if (window.PlexohShieldBridge) {
                        window.PlexohShieldBridge.onBackgroundTabBlocked(anchor.href || '');
                    }
                } catch (e) {}
            }
        }, true);
    })();
""".trimIndent()
