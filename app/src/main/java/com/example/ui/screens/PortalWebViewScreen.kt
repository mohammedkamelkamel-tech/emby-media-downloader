package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.download.PortalMediaDetector
import com.example.domain.model.DetectedPortalMedia
import com.example.security.UrlValidator
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PortalWebViewScreen(
    portalHomeUrl: String,
    detectedMedia: List<DetectedPortalMedia>,
    onMediaDetected: (DetectedPortalMedia) -> Unit,
    onClearDetectedMedia: () -> Unit,
    onPageInspected: (
        url: String,
        title: String?,
        hasSessionCookies: Boolean,
        videoTagsCount: Int,
        directDownloadLinksCount: Int
    ) -> Unit = { _, _, _, _, _ -> },
    onPageLoadError: (String) -> Unit = {},
    onDownloadRequested: (
        url: String,
        refererUrl: String?,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        displayTitle: String?
    ) -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var currentUrl by remember { mutableStateOf(portalHomeUrl) }
    var currentTitle by remember { mutableStateOf("الاستراحة الثانية") }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var pageErrorMessage by remember { mutableStateOf<String?>(null) }
    var showDetectedMediaSheet by remember { mutableStateOf(false) }
    var customFullscreenView by remember { mutableStateOf<View?>(null) }
    var customViewCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var webViewUserAgent by remember { mutableStateOf<String?>(null) }

    val webView = remember(context) {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(android.graphics.Color.parseColor("#0B0E14"))

            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(this, true)

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                @Suppress("DEPRECATION")
                databaseEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = true
                displayZoomControls = false
                setSupportMultipleWindows(false)
                javaScriptCanOpenWindowsAutomatically = false
            }
            webViewUserAgent = settings.userAgentString

            setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                CookieManager.getInstance().flush()
                onDownloadRequested(
                    url,
                    this.url ?: portalHomeUrl,
                    userAgent ?: settings.userAgentString,
                    contentDisposition,
                    mimeType,
                    this.title
                )
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val targetUrl = request?.url?.toString() ?: return true
                    val validUrl = UrlValidator.validateWebOrDownloadUrl(targetUrl) ?: return true
                    // Keep all valid http/https portal navigation inside the embedded WebView
                    if (view?.url != validUrl) {
                        pageErrorMessage = null
                    }
                    return false
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    isLoading = true
                    pageErrorMessage = null
                    if (!url.isNullOrBlank()) {
                        currentUrl = url
                    }
                    canGoBack = view?.canGoBack() == true
                    canGoForward = view?.canGoForward() == true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    isLoading = false
                    loadProgress = 100
                    val loadedUrl = url?.takeIf { it.isNotBlank() } ?: currentUrl
                    currentUrl = loadedUrl
                    if (!view?.title.isNullOrBlank()) {
                        currentTitle = view?.title.orEmpty()
                    }
                    canGoBack = view?.canGoBack() == true
                    canGoForward = view?.canGoForward() == true
                    // Persist login session cookies reliably to disk
                    val cm = CookieManager.getInstance()
                    cm.flush()
                    val hasCookies = !runCatching { cm.getCookie(portalHomeUrl) }.getOrNull().isNullOrBlank() ||
                        !runCatching { cm.getCookie(loadedUrl) }.getOrNull().isNullOrBlank()

                    // Passively inspect available playback & download capabilities (read-only counts)
                    val inspectScript = """
                        (function(){
                            try {
                                var v = document.querySelectorAll('video').length;
                                var links = Array.prototype.slice.call(document.querySelectorAll('a[href],a[download]'));
                                var dl = links.filter(function(a){
                                    var h = (a.getAttribute('href') || '').toLowerCase();
                                    return a.hasAttribute('download') || /\.(mp4|mkv|m4v|webm|mov|avi)(\?|$)/.test(h);
                                }).length;
                                return v + ',' + dl;
                            } catch(e) { return '0,0'; }
                        })();
                    """.trimIndent()
                    view?.evaluateJavascript(inspectScript) { rawResult ->
                        val cleaned = rawResult?.trim('"')?.split(',')
                        val videoCount = cleaned?.getOrNull(0)?.toIntOrNull() ?: 0
                        val dlCount = cleaned?.getOrNull(1)?.toIntOrNull() ?: 0
                        onPageInspected(loadedUrl, view.title, hasCookies, videoCount, dlCount)
                    } ?: onPageInspected(loadedUrl, null, hasCookies, 0, 0)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        isLoading = false
                        val errMsg = "تعذر الوصول إلى الاستراحة الثانية ($portalHomeUrl). تأكد من اتصالك بشبكة البوابة ثم أعد المحاولة."
                        pageErrorMessage = errMsg
                        onPageLoadError(errMsg)
                    }
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString()
                    if (!reqUrl.isNullOrBlank() && PortalMediaDetector.isDirectVideoUrl(reqUrl)) {
                        val safeName = PortalMediaDetector.buildSafeFileName(
                            url = reqUrl,
                            fallbackTitle = currentTitle
                        )
                        view?.post {
                            onMediaDetected(
                                DetectedPortalMedia(
                                    url = reqUrl,
                                    displayTitle = currentTitle.ifBlank { safeName },
                                    suggestedFileName = safeName,
                                    mimeType = null,
                                    refererUrl = currentUrl
                                )
                            )
                        }
                    }
                    return super.shouldInterceptRequest(view, request)
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    loadProgress = newProgress
                    if (newProgress >= 100) isLoading = false
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) {
                        currentTitle = title
                    }
                }

                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    customFullscreenView = view
                    customViewCallback = callback
                }

                override fun onHideCustomView() {
                    customViewCallback?.onCustomViewHidden()
                    customFullscreenView = null
                    customViewCallback = null
                }
            }

            val initialValid = UrlValidator.normalizePortalHomeUrl(portalHomeUrl) ?: UrlValidator.DEFAULT_PORTAL_URL
            loadUrl(initialValid)
        }
    }

    // Reload if user updates portal home URL in Settings
    var lastLoadedHomeUrl by remember { mutableStateOf(portalHomeUrl) }
    LaunchedEffect(portalHomeUrl) {
        if (portalHomeUrl != lastLoadedHomeUrl) {
            lastLoadedHomeUrl = portalHomeUrl
            val valid = UrlValidator.normalizePortalHomeUrl(portalHomeUrl) ?: UrlValidator.DEFAULT_PORTAL_URL
            pageErrorMessage = null
            onClearDetectedMedia()
            webView.loadUrl(valid)
        }
    }

    DisposableEffect(lifecycleOwner, webView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    CookieManager.getInstance().flush()
                    webView.onPause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    webView.onResume()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            CookieManager.getInstance().flush()
            customViewCallback?.onCustomViewHidden()
            webView.stopLoading()
            webView.destroy()
        }
    }

    BackHandler(enabled = customFullscreenView != null || canGoBack) {
        if (customFullscreenView != null) {
            customViewCallback?.onCustomViewHidden()
            customFullscreenView = null
            customViewCallback = null
        } else if (webView.canGoBack()) {
            webView.goBack()
        }
    }

    if (showDetectedMediaSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDetectedMediaSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.portal_detected_media_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (detectedMedia.isNotEmpty()) {
                        OutlinedButton(onClick = onClearDetectedMedia) {
                            Text(stringResource(R.string.action_clear_detected))
                        }
                    }
                }

                if (detectedMedia.isEmpty()) {
                    Text(
                        text = stringResource(R.string.portal_detected_media_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp)
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(items = detectedMedia, key = { it.url }) { media ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Movie,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = media.suggestedFileName,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = media.url,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Button(
                                        onClick = {
                                            CookieManager.getInstance().flush()
                                            onDownloadRequested(
                                                media.url,
                                                media.refererUrl ?: currentUrl,
                                                webViewUserAgent,
                                                null,
                                                media.mimeType,
                                                media.displayTitle
                                            )
                                            showDetectedMediaSheet = false
                                        },
                                        modifier = Modifier.testTag("portal_download_detected_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Download,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(stringResource(R.string.action_download_now))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Compact Dark Portal Navigation Bar
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { if (webView.canGoBack()) webView.goBack() },
                            enabled = canGoBack,
                            modifier = Modifier.testTag("portal_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.cd_portal_back)
                            )
                        }

                        IconButton(
                            onClick = { if (webView.canGoForward()) webView.goForward() },
                            enabled = canGoForward,
                            modifier = Modifier.testTag("portal_forward_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = stringResource(R.string.cd_portal_forward)
                            )
                        }

                        IconButton(
                            onClick = {
                                pageErrorMessage = null
                                if (isLoading) webView.stopLoading() else webView.reload()
                            },
                            modifier = Modifier.testTag("portal_reload_button")
                        ) {
                            Icon(
                                imageVector = if (isLoading) Icons.Filled.Close else Icons.Filled.Refresh,
                                contentDescription = stringResource(R.string.cd_portal_reload)
                            )
                        }

                        IconButton(
                            onClick = {
                                pageErrorMessage = null
                                val target = UrlValidator.normalizePortalHomeUrl(portalHomeUrl)
                                    ?: UrlValidator.DEFAULT_PORTAL_URL
                                webView.loadUrl(target)
                            },
                            modifier = Modifier.testTag("portal_home_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Home,
                                contentDescription = stringResource(R.string.cd_portal_home),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }

                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = currentTitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = currentUrl,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = MaterialTheme.colorScheme.secondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        IconButton(
                            onClick = { showDetectedMediaSheet = true },
                            modifier = Modifier.testTag("portal_detected_media_button")
                        ) {
                            if (detectedMedia.isNotEmpty()) {
                                BadgedBox(
                                    badge = {
                                        Badge(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        ) {
                                            Text(detectedMedia.size.toString())
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Download,
                                        contentDescription = stringResource(R.string.portal_detected_media_title),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.Download,
                                    contentDescription = stringResource(R.string.portal_detected_media_title),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (isLoading && loadProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { loadProgress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.5.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = Color.Transparent
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                AndroidView(
                    factory = { webView },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("portal_webview")
                )

                // Graceful offline/unreachable overlay when not on the Estiraha LAN
                if (pageErrorMessage != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.96f))
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.WifiOff,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(48.dp)
                                )
                                Text(
                                    text = stringResource(R.string.portal_unreachable_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = pageErrorMessage.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OutlinedButton(
                                        onClick = onOpenSettings,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("portal_error_settings_button")
                                    ) {
                                        Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(stringResource(R.string.tab_settings))
                                    }
                                    Button(
                                        onClick = {
                                            pageErrorMessage = null
                                            webView.reload()
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("portal_error_retry_button")
                                    ) {
                                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(stringResource(R.string.action_retry))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Fullscreen HTML5 video view overlay if triggered by portal player
        customFullscreenView?.let { fsView ->
            AndroidView(
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        setBackgroundColor(android.graphics.Color.BLACK)
                        (fsView.parent as? ViewGroup)?.removeView(fsView)
                        addView(
                            fsView,
                            FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
