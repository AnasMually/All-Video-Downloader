package com.anas_mugally.videodownloader.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.anas_mugally.videodownloader.R
import com.anas_mugally.videodownloader.data.LoginPlatform
import com.anas_mugally.videodownloader.data.PlatformCookieManager
import java.net.URLEncoder

private const val DEFAULT_BROWSER_URL = "https://m.youtube.com/"
private const val MEDIA_BRIDGE_NAME = "VideoBridge"

private const val VIDEO_OBSERVER_JS = """
(function() {
  if (window.__vdObserverInstalled) {
    window.__vdReport();
    return;
  }
  window.__vdObserverInstalled = true;
  window.__vdReport = function() {
    try {
      var hasVideo = !!document.querySelector('video');
      window.VideoBridge.onStateChanged(location.href || '', hasVideo);
    } catch (e) {}
  };
  var origPush = history.pushState;
  var origReplace = history.replaceState;
  if (origPush) {
    history.pushState = function() {
      var r = origPush.apply(this, arguments);
      setTimeout(window.__vdReport, 150);
      return r;
    };
  }
  if (origReplace) {
    history.replaceState = function() {
      var r = origReplace.apply(this, arguments);
      setTimeout(window.__vdReport, 150);
      return r;
    };
  }
  window.addEventListener('popstate', function() { setTimeout(window.__vdReport, 150); });
  setInterval(window.__vdReport, 1500);
  window.__vdReport();
})();
"""

private class BrowserVideoBridge(
    private val mainHandler: Handler,
    private val onState: (url: String, hasVideo: Boolean) -> Unit,
) {
    @JavascriptInterface
    fun onStateChanged(url: String?, hasVideo: Boolean) {
        val safeUrl = url?.trim().orEmpty()
        if (!safeUrl.startsWith("http://") && !safeUrl.startsWith("https://")) return
        mainHandler.post { onState(safeUrl, hasVideo) }
    }
}

private fun normalizeBrowserInput(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return DEFAULT_BROWSER_URL
    if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        return trimmed
    }
    if (!trimmed.contains(' ') && trimmed.contains('.') && !trimmed.startsWith('.')) {
        return "https://$trimmed"
    }
    val encoded = URLEncoder.encode(trimmed, Charsets.UTF_8.name())
    return "https://duckduckgo.com/?q=$encoded"
}

private fun isSupportedVideoPage(url: String): Boolean {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
    val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
    val path = uri.path?.lowercase().orEmpty()
    val query = uri.query?.lowercase().orEmpty()
    return when {
        host.contains("youtube.com") && (path.startsWith("/watch") || path.startsWith("/shorts/") || path.startsWith("/live/") || query.contains("v=")) -> true
        host == "youtu.be" && path.length > 1 -> true
        (host.contains("facebook.com") || host == "fb.watch") && (path.contains("/reel") || path.contains("/video") || path.contains("/watch") || path.contains("/share/") || query.contains("v=")) -> true
        host.contains("instagram.com") && (path.contains("/reel/") || path.contains("/reels/") || path.contains("/p/") || path.contains("/tv/")) -> true
        (host.contains("x.com") || host.contains("twitter.com")) && path.contains("/status/") -> true
        host.contains("tiktok.com") && (path.contains("/video/") || host.contains("/photo/") || host.startsWith("vt.") || host.startsWith("vm.")) -> true
        host.contains("vimeo.com") && path.any(Char::isDigit) -> true
        host.contains("reddit.com") && path.contains("/comments/") -> true
        host.contains("dailymotion.com") && path.contains("/video/") -> true
        host.contains("soundcloud.com") && path.count { it == '/' } >= 2 -> true
        else -> false
    }
}

private fun isDirectMediaRequest(url: String): Boolean {
    val clean = url.substringBefore('?').lowercase()
    return clean.endsWith(".mp4") || clean.endsWith(".m3u8") || clean.endsWith(".mpd")
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    initialUrl: String?,
    pendingVideoUrl: String?,
    signedInPlatforms: Set<LoginPlatform>,
    onDownloadCurrentUrl: (String) -> Unit,
    onLoginCompleted: (String) -> Unit,
    onSignedInChanged: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember { mutableStateOf(initialUrl?.takeIf(String::isNotBlank) ?: DEFAULT_BROWSER_URL) }
    var addressText by remember { mutableStateOf(currentUrl) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var videoElementDetected by remember { mutableStateOf(false) }
    var mediaRequestDetected by remember { mutableStateOf(false) }

    val showDownloadFab = remember(currentUrl, videoElementDetected, mediaRequestDetected) {
        isSupportedVideoPage(currentUrl) || videoElementDetected || mediaRequestDetected
    }

    LaunchedEffect(initialUrl) {
        val target = initialUrl?.takeIf(String::isNotBlank) ?: return@LaunchedEffect
        val wv = webViewRef
        if (wv != null && wv.url != target) {
            addressText = target
            currentUrl = target
            mediaRequestDetected = false
            videoElementDetected = false
            wv.loadUrl(target)
        }
    }

    BackHandler(enabled = canGoBack) {
        webViewRef?.goBack()
    }

    DisposableEffect(Unit) {
        onDispose {
            PlatformCookieManager.flush()
            webViewRef?.apply {
                stopLoading()
                removeJavascriptInterface(MEDIA_BRIDGE_NAME)
                (parent as? ViewGroup)?.removeView(this)
                destroy()
            }
            webViewRef = null
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Surface(
                tonalElevation = 2.dp,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        IconButton(
                            onClick = { webViewRef?.goBack() },
                            enabled = canGoBack,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_arrow_back),
                                contentDescription = stringResource(R.string.browser_back),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        IconButton(
                            onClick = { webViewRef?.goForward() },
                            enabled = canGoForward,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_arrow_forward),
                                contentDescription = stringResource(R.string.browser_forward),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        OutlinedTextField(
                            value = addressText,
                            onValueChange = { addressText = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.browser_url_hint),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            },
                            textStyle = MaterialTheme.typography.bodySmall,
                            shape = RoundedCornerShape(14.dp),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Go,
                            ),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    val target = normalizeBrowserInput(addressText)
                                    focusManager.clearFocus()
                                    addressText = target
                                    mediaRequestDetected = false
                                    videoElementDetected = false
                                    webViewRef?.loadUrl(target)
                                },
                            ),
                        )
                        IconButton(
                            onClick = {
                                val wv = webViewRef
                                if (isLoading) wv?.stopLoading() else wv?.reload()
                            },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (isLoading) R.drawable.ic_close else R.drawable.ic_refresh,
                                ),
                                contentDescription = stringResource(
                                    if (isLoading) R.string.browser_stop else R.string.browser_reload,
                                ),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LoginPlatform.entries.forEach { platform ->
                            val isActive = PlatformCookieManager.platformForUrl(currentUrl) == platform
                            val isSignedIn = platform in signedInPlatforms
                            FilterChip(
                                selected = isActive,
                                onClick = {
                                    focusManager.clearFocus()
                                    addressText = platform.homeUrl
                                    mediaRequestDetected = false
                                    videoElementDetected = false
                                    webViewRef?.loadUrl(platform.homeUrl)
                                },
                                label = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        if (isSignedIn) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primary),
                                            )
                                        }
                                        Text(
                                            text = platform.displayName,
                                            maxLines = 1,
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = !pendingVideoUrl.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.login_banner_message),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                PlatformCookieManager.flush()
                                onSignedInChanged()
                                pendingVideoUrl?.let(onLoginCompleted)
                            },
                        ) {
                            Text(
                                text = stringResource(R.string.login_done_retry),
                                maxLines = 1,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }

            if (isLoading) {
                LinearProgressIndicator(
                    progress = { (loadProgress / 100f).coerceIn(0.05f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { context ->
                    WebView(context).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        val cookieManager = CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)
                        cookieManager.setAcceptThirdPartyCookies(this, true)
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            loadsImagesAutomatically = true
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            builtInZoomControls = true
                            displayZoomControls = false
                            setSupportZoom(true)
                            mediaPlaybackRequiresUserGesture = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            allowFileAccess = false
                            allowContentAccess = false
                            userAgentString = PlatformCookieManager.browserUserAgent(userAgentString)
                        }
                        addJavascriptInterface(
                            BrowserVideoBridge(mainHandler) { url, hasVideo ->
                                if (url != currentUrl) {
                                    currentUrl = url
                                    addressText = url
                                    mediaRequestDetected = false
                                }
                                videoElementDetected = hasVideo
                                canGoBack = canGoBack()
                                canGoForward = canGoForward()
                            },
                            MEDIA_BRIDGE_NAME,
                        )
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                                isLoading = newProgress in 1..99
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean {
                                val reqUrl = request?.url?.toString() ?: return false
                                return !(reqUrl.startsWith("http://") || reqUrl.startsWith("https://"))
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                isLoading = true
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    addressText = url
                                    mediaRequestDetected = false
                                    videoElementDetected = false
                                }
                                canGoBack = view?.canGoBack() == true
                                canGoForward = view?.canGoForward() == true
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                isLoading = false
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    addressText = url
                                }
                                canGoBack = view?.canGoBack() == true
                                canGoForward = view?.canGoForward() == true
                                PlatformCookieManager.flush()
                                onSignedInChanged()
                                view?.evaluateJavascript(VIDEO_OBSERVER_JS, null)
                            }

                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): WebResourceResponse? {
                                val reqUrl = request?.url?.toString()
                                if (reqUrl != null && isDirectMediaRequest(reqUrl) && !mediaRequestDetected) {
                                    mainHandler.post { mediaRequestDetected = true }
                                }
                                return super.shouldInterceptRequest(view, request)
                            }
                        }
                        webViewRef = this
                        loadUrl(currentUrl)
                    }
                },
            )
        }

        AnimatedVisibility(
            visible = showDownloadFab,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 16.dp),
        ) {
            ExtendedFloatingActionButton(
                onClick = {
                    PlatformCookieManager.flush()
                    onSignedInChanged()
                    onDownloadCurrentUrl(currentUrl)
                },
                icon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_download),
                        contentDescription = null,
                    )
                },
                text = {
                    Text(text = stringResource(R.string.download_this_video))
                },
            )
        }
    }
}
