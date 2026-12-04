package com.example.reelforge

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.videodownloader.OwnLinkAnalyzer
import com.example.videodownloader.VideoDownloaderEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.resume

private const val DEFAULT_HOME_URL = "https://www.google.com"
private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

private val MEDIA_EXTENSIONS = setOf(
    "mp4", "m4v", "webm", "mov", "mkv",
    "mp3", "m4a", "aac", "ogg", "flac", "wav",
    "m3u8", "mpd"
)

// Runs inside the open page and returns a JSON array (as a string) of media URLs it can see.
private const val MEDIA_SCRAPE_JS = """
(function() {
  var urls = [];
  function add(u) {
    if (u && /^https?:/i.test(u) && urls.indexOf(u) < 0) urls.push(u);
  }
  var metas = document.querySelectorAll(
    'meta[property="og:video"],meta[property="og:video:url"],' +
    'meta[property="og:video:secure_url"],meta[name="twitter:player:stream"],' +
    'meta[property="og:audio"]'
  );
  for (var i = 0; i < metas.length; i++) add(metas[i].content);
  var media = document.querySelectorAll('video,video source,audio,audio source');
  for (var j = 0; j < media.length; j++) {
    add(media[j].currentSrc);
    add(media[j].src);
  }
  return JSON.stringify(urls);
})();
"""

private data class DetectedMedia(
    val url: String,
    val name: String,
    val ext: String,
    val mime: String,
    val isStream: Boolean
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    ReelForgeApp()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReelForgeApp() {
    var selectedTab by remember { mutableIntStateOf(0) }
    var sharedDownloadUrl by remember { mutableStateOf("") }
    var activeBrowserUrl by remember { mutableStateOf(DEFAULT_HOME_URL) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val sendUrlToDownloader: (String) -> Unit = { rawUrl ->
        val cleaned = normalizeUrlInput(rawUrl)
        sharedDownloadUrl = cleaned
        selectedTab = 1
        scope.launch {
            snackbarHostState.showSnackbar("Sent to Cloudinary: $cleaned")
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = {
                        Icon(
                            imageVector = Icons.Default.Public,
                            contentDescription = "Browser"
                        )
                    },
                    label = { Text("Browser") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Cloudinary"
                        )
                    },
                    label = { Text("Cloudinary") }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> WebBrowserWithDownloaderScreen(
                    currentUrl = activeBrowserUrl,
                    onUrlChanged = { activeBrowserUrl = it },
                    onSendToDownloader = sendUrlToDownloader
                )

                else -> DownloaderTabScreen(
                    initialUrl = sharedDownloadUrl,
                    onUrlConsumed = { sharedDownloadUrl = it }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebBrowserWithDownloaderScreen(
    currentUrl: String,
    onUrlChanged: (String) -> Unit,
    onSendToDownloader: (String) -> Unit
) {
    val appContext = LocalContext.current
    val scope = rememberCoroutineScope()

    var addressInput by remember(currentUrl) { mutableStateOf(currentUrl) }
    var desktopMode by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var pageTitle by remember { mutableStateOf("ReelForge Browser") }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    // Media URLs caught from the page's network traffic (VidMate-style sniffing)
    val sniffed = remember { CopyOnWriteArrayList<String>() }
    var sniffedCount by remember { mutableIntStateOf(0) }

    // Download sheet state
    var sheetVisible by remember { mutableStateOf(false) }
    var analysisRunning by remember { mutableStateOf(false) }
    var analysisTitle by remember { mutableStateOf("Analysing") }
    var analysisMessage by remember { mutableStateOf("") }
    var analysisProgress by remember { mutableStateOf<Float?>(null) }
    var mediaItems by remember { mutableStateOf<List<DetectedMedia>>(emptyList()) }
    var showExtractorOption by remember { mutableStateOf(false) }
    var currentPageUrl by remember { mutableStateOf("") }

    val applyUserAgent: (WebView, Boolean) -> Unit = { wv, isDesktop ->
        val baseAgent = wv.settings.userAgentString
            .replace("; Mobile", "")
            .replace("Mobile ", "")
        wv.settings.userAgentString = if (isDesktop) {
            DESKTOP_USER_AGENT
        } else {
            baseAgent
        }
        wv.settings.useWideViewPort = isDesktop
        wv.settings.loadWithOverviewMode = isDesktop
    }

    val navigateToInput: () -> Unit = {
        val target = normalizeUrlInput(addressInput)
        addressInput = target
        onUrlChanged(target)
        webViewRef?.loadUrl(target)
    }

    val runDownload: (DetectedMedia) -> Unit = go@{ item ->
        if (analysisRunning) return@go
        analysisRunning = true
        analysisTitle = "Downloading"
        analysisMessage = item.name
        analysisProgress = null
        scope.launch {
            try {
                val message = if (item.isStream) {
                    downloadViaExtractor(appContext, item.url) { text, value ->
                        analysisMessage = text
                        analysisProgress = value
                    }
                } else {
                    val id = VideoDownloaderEngine.enqueueDirectUrl(appContext, item.url)
                    "Download started (ID $id): ${item.name}\n" +
                        "Saved in your phone's AllDownloader folder. Check the notification bar."
                }
                analysisTitle = "Done"
                analysisMessage = message
                mediaItems = emptyList()
                showExtractorOption = false
            } catch (e: Exception) {
                analysisTitle = "Could not download"
                analysisMessage = e.message ?: "Failed to download this file."
            } finally {
                analysisRunning = false
                analysisProgress = null
            }
        }
    }

    val startAnalysis: () -> Unit = start@{
        if (analysisRunning) return@start
        val wv = webViewRef
        val pageUrl = wv?.url?.takeIf { it.isNotBlank() } ?: normalizeUrlInput(addressInput)
        currentPageUrl = pageUrl

        Toast.makeText(
            appContext,
            "parsing...., please wait a few seconds....",
            Toast.LENGTH_SHORT
        ).show()
        sheetVisible = true
        analysisRunning = true
        analysisTitle = "Analysing"
        analysisMessage = "Looking for videos and audio on this page..."
        analysisProgress = null
        mediaItems = emptyList()
        showExtractorOption = false

        scope.launch {
            try {
                val found = findMedia(wv, pageUrl, sniffed.toList())
                mediaItems = found
                if (found.isNotEmpty()) {
                    analysisTitle = "Select to download"
                    analysisMessage = "${found.size} file(s) found. Tap one to save it to your phone."
                } else {
                    analysisTitle = "Nothing found yet"
                    analysisMessage = "Play the video on the page first, then tap download again. " +
                        "You can also try the site extractor."
                }
                showExtractorOption = true
            } catch (e: Exception) {
                analysisTitle = "Could not analyse"
                analysisMessage = e.message ?: "Failed to analyse this page."
                showExtractorOption = true
            } finally {
                analysisRunning = false
                analysisProgress = null
            }
        }
    }

    BackHandler(enabled = canGoBack) {
        webViewRef?.goBack()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = { webViewRef?.goBack() },
                enabled = canGoBack
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back"
                )
            }
            IconButton(
                onClick = { webViewRef?.goForward() },
                enabled = canGoForward
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "Forward"
                )
            }
            IconButton(onClick = { webViewRef?.reload() }) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Reload"
                )
            }
            OutlinedTextField(
                value = addressInput,
                onValueChange = { addressInput = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Enter URL or search...") }
            )
            Button(
                onClick = navigateToInput,
                modifier = Modifier.height(52.dp)
            ) {
                Text("Go")
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            FilterChip(
                selected = desktopMode,
                onClick = {
                    val nextDesktop = !desktopMode
                    desktopMode = nextDesktop
                    webViewRef?.let { wv ->
                        applyUserAgent(wv, nextDesktop)
                        wv.reload()
                    }
                },
                label = {
                    Text(if (desktopMode) "Desktop Site" else "Mobile Site")
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (desktopMode) {
                            Icons.Default.DesktopWindows
                        } else {
                            Icons.Default.Smartphone
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            )

            Button(onClick = startAnalysis, enabled = !analysisRunning) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Download Page")
            }
        }

        Text(
            text = pageTitle,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
        )

        if (isLoading) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            HorizontalDivider()
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        applyUserAgent(this, desktopMode)

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean = false

                            // Called for every request the page makes; we only watch for media.
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                val raw = request?.url?.toString()
                                if (raw != null && looksLikeMediaRequest(raw)) {
                                    val cleaned = cleanMediaUrl(raw)
                                    if (!sniffed.contains(cleaned)) {
                                        sniffed.add(cleaned)
                                        while (sniffed.size > 40) sniffed.removeAt(0)
                                        view?.post { sniffedCount = sniffed.size }
                                    }
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun onPageStarted(
                                view: WebView?,
                                url: String?,
                                favicon: Bitmap?
                            ) {
                                isLoading = true
                                sniffed.clear()
                                sniffedCount = 0
                                url?.let {
                                    addressInput = it
                                    onUrlChanged(it)
                                }
                                view?.let {
                                    canGoBack = it.canGoBack()
                                    canGoForward = it.canGoForward()
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                isLoading = false
                                view?.title?.takeIf { it.isNotBlank() }?.let { pageTitle = it }
                                url?.let {
                                    addressInput = it
                                    onUrlChanged(it)
                                }
                                view?.let {
                                    canGoBack = it.canGoBack()
                                    canGoForward = it.canGoForward()
                                }
                            }
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                                isLoading = newProgress in 1..99
                            }

                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                title?.takeIf { it.isNotBlank() }?.let { pageTitle = it }
                            }
                        }

                        setDownloadListener(DownloadListener { url, _, _, _, _ ->
                            if (!url.isNullOrBlank()) {
                                onSendToDownloader(url)
                            }
                        })

                        webViewRef = this
                        loadUrl(currentUrl)
                    }
                },
                update = { wv ->
                    webViewRef = wv
                    applyUserAgent(wv, desktopMode)
                }
            )

            FloatingActionButton(
                onClick = startAnalysis,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
                containerColor = Color(0xFFB71C1C),
                contentColor = Color.White
            ) {
                BadgedBox(
                    badge = {
                        if (sniffedCount > 0) {
                            Badge { Text(sniffedCount.toString()) }
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "Download from this page"
                    )
                }
            }
        }
    }

    if (sheetVisible) {
        ModalBottomSheet(onDismissRequest = { sheetVisible = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = analysisTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center
                )

                if (analysisRunning) {
                    val progressValue = analysisProgress
                    if (progressValue == null) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(
                            progress = { progressValue.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Text(
                    text = analysisMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )

                if (!analysisRunning && mediaItems.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(mediaItems) { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (item.isStream) {
                                            "Stream (${item.ext.uppercase()}) - saved via extractor"
                                        } else {
                                            "${item.mime} - .${item.ext}"
                                        },
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                                Button(onClick = { runDownload(item) }) {
                                    Icon(
                                        imageVector = Icons.Default.Download,
                                        contentDescription = "Download",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (!analysisRunning && showExtractorOption && analysisTitle != "Done") {
                    OutlinedButton(
                        onClick = {
                            runDownload(
                                DetectedMedia(
                                    url = currentPageUrl,
                                    name = "Whole page via site extractor",
                                    ext = "",
                                    mime = "",
                                    isStream = true
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Try site extractor for this page")
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

private fun looksLikeMediaRequest(url: String): Boolean {
    if (!url.startsWith("http", ignoreCase = true)) return false
    val lower = url.lowercase()
    if (lower.contains("googlevideo.com") || lower.contains("youtube.com")) return false
    val path = lower.substringBefore('?').substringBefore('#')
    val ext = path.substringAfterLast('.', "")
    return ext in MEDIA_EXTENSIONS
}

// Some CDNs serve a video in byte-range pieces; dropping the range params gives the whole file.
private fun cleanMediaUrl(url: String): String {
    var cleaned = url.replace(Regex("[?&](bytestart|byteend)=[^&]*"), "")
    if (!cleaned.contains('?') && cleaned.contains('&')) {
        cleaned = cleaned.replaceFirst('&', '?')
    }
    return cleaned
}

/**
 * Collects every media URL we can see (the page URL itself, URLs caught from network traffic,
 * and video/audio tags read from the page), checks each one, and returns the real files.
 */
private suspend fun findMedia(
    webView: WebView?,
    pageUrl: String,
    sniffedUrls: List<String>
): List<DetectedMedia> {
    val candidates = LinkedHashSet<String>()
    candidates.add(pageUrl)
    if (webView != null) {
        candidates.addAll(withContext(Dispatchers.Main) { scrapeMediaUrls(webView) })
    }
    candidates.addAll(sniffedUrls.asReversed())

    val inspected = coroutineScope {
        candidates.take(12).map { candidate ->
            async(Dispatchers.IO) {
                runCatching { OwnLinkAnalyzer.inspect(candidate) }.getOrNull()
            }
        }.awaitAll()
    }

    val seen = HashSet<String>()
    val results = ArrayList<DetectedMedia>()
    for (info in inspected) {
        if (info == null || !seen.add(info.finalUrl)) continue
        val stream = info.extension == "m3u8" || info.extension == "mpd" ||
            info.mimeType.contains("mpegurl") || info.mimeType == "application/dash+xml"
        results.add(
            DetectedMedia(
                url = info.finalUrl,
                name = info.fileName,
                ext = info.extension,
                mime = info.mimeType,
                isStream = stream
            )
        )
    }
    return results
}

private suspend fun downloadViaExtractor(
    context: Context,
    url: String,
    onStatus: (String, Float?) -> Unit
): String {
    onStatus("Starting the site extractor...", 0f)
    val receipt = VideoDownloaderEngine.downloadWithPythonWorker(context, url) { value, _, line ->
        onStatus(if (line.isNotBlank()) line.take(120) else "Downloading...", value.coerceIn(0f, 1f))
    }
    return "Download complete!\n${receipt.fileName}\nSaved in ${receipt.savedLocation}"
}

private suspend fun scrapeMediaUrls(webView: WebView): List<String> =
    suspendCancellableCoroutine { cont ->
        webView.evaluateJavascript(MEDIA_SCRAPE_JS) { raw ->
            val urls = try {
                val text = JSONTokener(raw ?: "null").nextValue() as? String
                if (text.isNullOrBlank()) {
                    emptyList()
                } else {
                    val array = JSONArray(text)
                    (0 until array.length()).map { array.getString(it) }
                }
            } catch (_: Exception) {
                emptyList()
            }
            if (cont.isActive) cont.resume(urls)
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloaderTabScreen(
    initialUrl: String,
    onUrlConsumed: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var urlInput by remember(initialUrl) { mutableStateOf(initialUrl) }
    var cloudName by remember { mutableStateOf("") }
    var uploadPreset by remember { mutableStateOf("") }
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var statusMessage by remember {
        mutableStateOf("Paste a link or tap 'Download Page' inside the Browser tab.")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TopAppBar(title = { Text("Cloudinary") })

        OutlinedTextField(
            value = urlInput,
            onValueChange = {
                urlInput = it
                onUrlConsumed(it)
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !isProcessing,
            label = { Text("Media / Page URL") },
            placeholder = { Text("https://...") },
            singleLine = true
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = cloudName,
                onValueChange = { cloudName = it.trim() },
                modifier = Modifier.weight(1f),
                enabled = !isProcessing,
                label = { Text("Cloud Name") },
                placeholder = { Text("optional") },
                singleLine = true
            )
            OutlinedTextField(
                value = uploadPreset,
                onValueChange = { uploadPreset = it.trim() },
                modifier = Modifier.weight(1f),
                enabled = !isProcessing,
                label = { Text("Upload Preset") },
                placeholder = { Text("unsigned") },
                singleLine = true
            )
        }

        Button(
            onClick = {
                val target = normalizeUrlInput(urlInput)
                isProcessing = true
                progress = 0f
                statusMessage = "Checking link..."
                scope.launch {
                    try {
                        val info = withContext(Dispatchers.IO) {
                            OwnLinkAnalyzer.inspect(target)
                        }

                        if (info != null) {
                            var finalDownloadUrl = info.finalUrl

                            if (cloudName.isNotBlank() && uploadPreset.isNotBlank()) {
                                statusMessage = "Pushing to Cloudinary ($cloudName)..."
                                val uploadedUrl = withContext(Dispatchers.IO) {
                                    pushRemoteUrlToCloudinary(
                                        cloudName = cloudName,
                                        uploadPreset = uploadPreset,
                                        remoteFileUrl = finalDownloadUrl
                                    )
                                }
                                if (!uploadedUrl.isNullOrBlank()) {
                                    finalDownloadUrl = uploadedUrl
                                }
                            }

                            val downloadId = VideoDownloaderEngine.enqueueDirectUrl(
                                context,
                                finalDownloadUrl
                            )
                            statusMessage = "Download started (ID $downloadId): ${info.fileName}. " +
                                "Check the notification bar; it saves in your phone's Downloads/Movies/Music > AllDownloader folder."
                        } else {
                            statusMessage = "Searching for downloadable media on this page..."
                            val receipt = VideoDownloaderEngine.downloadWithPythonWorker(
                                context,
                                target
                            ) { value, _, line ->
                                progress = value.coerceIn(0f, 1f)
                                if (line.isNotBlank()) statusMessage = line.take(150)
                            }
                            progress = 1f
                            statusMessage = "Download complete! ${receipt.fileName} saved in ${receipt.savedLocation}"
                        }
                    } catch (e: Exception) {
                        statusMessage = "Error: ${e.message ?: "Failed to process URL"}"
                    } finally {
                        isProcessing = false
                    }
                }
            },
            enabled = !isProcessing,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Default.Download,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(if (isProcessing) "Processing..." else "Push & Download")
        }

        if (isProcessing) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Surface(
            tonalElevation = 2.dp,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = statusMessage,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(12.dp)
            )
        }
    }
}

private fun pushRemoteUrlToCloudinary(
    cloudName: String,
    uploadPreset: String,
    remoteFileUrl: String
): String? {
    val endpointHost = "api.cloudinary.com"
    val endpoint = URL("https://$endpointHost/v1_1/$cloudName/auto/upload")
    val boundary = "----ReelForgeBoundary${System.currentTimeMillis()}"
    val connection = (endpoint.openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        doOutput = true
        connectTimeout = 20000
        readTimeout = 30000
        setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
    }

    return try {
        DataOutputStream(connection.outputStream).use { out ->
            out.writeBytes("--$boundary\r\n")
            out.writeBytes("Content-Disposition: form-data; name=\"upload_preset\"\r\n\r\n")
            out.writeBytes("$uploadPreset\r\n")

            out.writeBytes("--$boundary\r\n")
            out.writeBytes("Content-Disposition: form-data; name=\"file\"\r\n\r\n")
            out.writeBytes("$remoteFileUrl\r\n")

            out.writeBytes("--$boundary--\r\n")
            out.flush()
        }

        val stream = if (connection.responseCode in 200..299) {
            connection.inputStream
        } else {
            connection.errorStream
        }
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (connection.responseCode !in 200..299) {
            throw IllegalStateException("Cloudinary HTTP ${connection.responseCode}: $body")
        }
        val json = JSONObject(body)
        json.optString("secure_url").ifBlank { json.optString("url") }.ifBlank { null }
    } finally {
        connection.disconnect()
    }
}

private fun normalizeUrlInput(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return DEFAULT_HOME_URL
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
        return trimmed
    }
    val looksLikeDomain = trimmed.contains(".") && !trimmed.contains(" ")
    return if (looksLikeDomain) {
        "https://$trimmed"
    } else {
        "https://www.google.com/search?q=${trimmed.replace(" ", "+")}"
    }
}
