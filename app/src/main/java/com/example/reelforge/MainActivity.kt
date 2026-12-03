package com.example.reelforge

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.ViewGroup
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.videodownloader.OwnLinkAnalyzer
import com.example.videodownloader.VideoDownloaderEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL

private const val DEFAULT_HOME_URL = "https://www.google.com"
private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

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

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebBrowserWithDownloaderScreen(
    currentUrl: String,
    onUrlChanged: (String) -> Unit,
    onSendToDownloader: (String) -> Unit
) {
    var addressInput by remember(currentUrl) { mutableStateOf(currentUrl) }
    var desktopMode by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var pageTitle by remember { mutableStateOf("ReelForge Browser") }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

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

            Button(
                onClick = {
                    val targetUrl = webViewRef?.url?.takeIf { it.isNotBlank() } ?: addressInput
                    onSendToDownloader(targetUrl)
                }
            ) {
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

        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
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
    var statusMessage by remember {
        mutableStateOf("Paste a link or tap 'Download Page' inside the Browser tab.")
    }

    val linkAnalyzer = remember { OwnLinkAnalyzer() }
    val downloaderEngine = remember(context) { VideoDownloaderEngine(context) }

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
                if (target.isBlank()) {
                    statusMessage = "Enter a valid URL first."
                    return@Button
                }
                isProcessing = true
                statusMessage = "Analyzing link with OwnLinkAnalyzer..."
                scope.launch {
                    try {
                        val analysisResult = withContext(Dispatchers.IO) {
                            linkAnalyzer.analyze(target)
                        }
                        val resolvedUrl = analysisResult.toString().ifBlank { target }
                        var finalDownloadUrl = resolvedUrl

                        if (cloudName.isNotBlank() && uploadPreset.isNotBlank()) {
                            statusMessage = "Pushing to Cloudinary ($cloudName)..."
                            val uploadedUrl = withContext(Dispatchers.IO) {
                                pushRemoteUrlToCloudinary(
                                    cloudName = cloudName,
                                    uploadPreset = uploadPreset,
                                    remoteFileUrl = resolvedUrl
                                )
                            }
                            if (!uploadedUrl.isNullOrBlank()) {
                                finalDownloadUrl = uploadedUrl
                            }
                        }

                        statusMessage = "Starting download via VideoDownloaderEngine..."
                        val engineResult = withContext(Dispatchers.IO) {
                            downloaderEngine.download(finalDownloadUrl)
                        }
                        val downloadId = enqueueDownloadManager(
                            context = context,
                            downloadUrl = finalDownloadUrl
                        )
                        statusMessage = if (downloadId != null) {
                            "Queued ($downloadId) & Cloudinary ready: $finalDownloadUrl ($engineResult)"
                        } else {
                            "Engine result: $engineResult — URL: $finalDownloadUrl"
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

private fun enqueueDownloadManager(
    context: Context,
    downloadUrl: String
): Long? {
    val uri = Uri.parse(downloadUrl)
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return null

    val fileName = URLUtil.guessFileName(downloadUrl, null, null)
        .ifBlank { "reelforge_media_${System.currentTimeMillis()}" }
    val request = DownloadManager.Request(uri)
        .setTitle(fileName)
        .setDescription("ReelForge Cloudinary Downloader")
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)

    val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
    return dm?.enqueue(request)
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
