package com.example.reelforge

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Smartphone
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume

private const val DEFAULT_HOME_URL = "https://www.google.com"
private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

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

    // In-place download analysis state (bottom sheet)
    var sheetVisible by remember { mutableStateOf(false) }
    var analysisRunning by remember { mutableStateOf(false) }
    var analysisTitle by remember { mutableStateOf("Analysing") }
    var analysisMessage by remember { mutableStateOf("") }
    var analysisProgress by remember { mutableStateOf<Float?>(null) }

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

    val startPageDownload: () -> Unit = start@{
        if (analysisRunning) return@start
        val wv = webViewRef
        val pageUrl = wv?.url?.takeIf { it.isNotBlank() } ?: normalizeUrlInput(addressInput)

        Toast.makeText(
            appContext,
            "parsing...., please wait a few seconds....",
            Toast.LENGTH_SHORT
        ).show()
        sheetVisible = true
        analysisRunning = true
        analysisTitle = "Analysing"
        analysisMessage = "Looking for the video on this page..."
        analysisProgress = null

        scope.launch {
            try {
                val result = analyzeAndDownload(appContext, wv, pageUrl) { message, progress ->
                    analysisMessage = message
                    analysisProgress = progress
                }
                analysisTitle = "Done"
                analysisMessage = result
                analysisProgress = 1f
            } catch (e: Exception) {
                analysisTitle = "Could not download"
                analysisMessage = e.message ?: "Failed to download from this page."
                analysisProgress = 0f
            } finally {
                analysisRunning = false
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

            Button(onClick = startPageDownload, enabled = !analysisRunning) {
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

                            override fun onPageStarted(
                                view: WebView?,
                                url: String?,
                                favicon: Bitmap?
                            ) {
                                isLoading = true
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
                onClick = startPageDownload,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
                containerColor = Color(0xFFB71C1C),
                contentColor = Color.White
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = "Download this page"
                )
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
                val progressValue = analysisProgress
                if (analysisRunning && progressValue == null) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { (progressValue ?: 0f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(
                    text = analysisMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

/**
 * Analyses the open page and downloads its media to the phone:
 * 1) the URL itself is a direct file, 2) a video/audio URL is found inside the page,
 * 3) yt-dlp fallback for supported sites.
 * Returns a success message, or throws with a readable reason.
 */
private suspend fun analyzeAndDownload(
    context: Context,
    webView: WebView?,
    pageUrl: String,
    onStatus: (String, Float?) -> Unit
): String {
    onStatus("Checking the link...", null)
    val direct = withContext(Dispatchers.IO) { OwnLinkAnalyzer.inspect(pageUrl) }
    if (direct != null) {
        val id = VideoDownloaderEngine.enqueueDirectUrl(context, direct.finalUrl)
        return "Download started (ID $id): ${direct.fileName}\nSaved in your phone's AllDownloader folder. Check the notification bar."
    }

    if (webView != null) {
        onStatus("Reading the page for video links...", null)
        val candidates = withContext(Dispatchers.Main) { scrapeMediaUrls(webView) }
        for (candidate in candidates.take(6)) {
            val info = withContext(Dispatchers.IO) { OwnLinkAnalyzer.inspect(candidate) } ?: continue
            val id = VideoDownloaderEngine.enqueueDirectUrl(context, info.finalUrl)
            return "Download started (ID $id): ${info.fileName}\nSaved in your phone's AllDownloader folder. Check the notification bar."
        }
    }

    onStatus("Trying the site extractor...", 0f)
    val receipt = VideoDownloaderEngine.downloadWithPythonWorker(context, pageUrl) { value, _, line ->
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
