package com.dxmaster.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

object WebSetup {

    const val DESKTOP_UA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/124.0.0.0 Safari/537.36"

    fun mobileUa(ctx: Context): String =
        WebSettings.getDefaultUserAgent(ctx).replace("; wv", "").replace("Version/4.0 ", "")

    fun profilesSupported(): Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    fun cookieManagerFor(profile: String): CookieManager =
        if (profilesSupported()) ProfileStore.getInstance().getOrCreateProfile(profile).cookieManager
        else CookieManager.getInstance()

    /** প্রতিটি WebView-কে আলাদা প্রোফাইল (আলাদা কুকি/সেশন) দেয়। */
    @SuppressLint("SetJavaScriptEnabled")
    fun configure(web: WebView, profile: String) {
        if (profilesSupported()) WebViewCompat.setProfile(web, profile)
        runCatching { cookieManagerFor(profile).setAcceptThirdPartyCookies(web, true) }

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            javaScriptCanOpenWindowsAutomatically = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = false
            allowFileAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = mobileUa(web.context)
        }
    }

    fun setDesktop(web: WebView, on: Boolean) {
        web.settings.apply {
            userAgentString = if (on) DESKTOP_UA else mobileUa(web.context)
            useWideViewPort = true
            loadWithOverviewMode = on
        }
        web.reload()
    }

    fun setupDownloads(web: WebView, profile: String) {
        web.setDownloadListener { url, ua, cd, mime, _ ->
            try {
                val req = DownloadManager.Request(Uri.parse(url))
                req.setMimeType(mime)
                req.addRequestHeader("User-Agent", ua)
                cookieManagerFor(profile).getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
                val name = URLUtil.guessFileName(url, cd, mime)
                req.setTitle(name)
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                (web.context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                Toast.makeText(web.context, "⬇ Downloading: $name", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(web.context, "Download failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

class DxWebViewClient(
    private val ext: ExtensionManager,
    private val onUrl: (String) -> Unit = {}
) : WebViewClient() {

    override fun onPageFinished(view: WebView, url: String?) {
        if (url != null) {
            onUrl(url)
            ext.inject(view, url)
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        return when (request.url.scheme) {
            "http", "https", "about", "blob", "data" -> false
            "intent" -> true // অ্যাপ খোলা ব্লক, যাতে ID আলাদা থাকে
            else -> {
                try {
                    view.context.startActivity(
                        Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Exception) {
                }
                true
            }
        }
    }
}

class DxChromeClient(
    private val activity: Activity,
    private val onProgress: (Int) -> Unit,
    private val chooser: (ValueCallback<Array<Uri>>, FileChooserParams) -> Boolean
) : WebChromeClient() {

    override fun onProgressChanged(view: WebView, newProgress: Int) = onProgress(newProgress)

    override fun onPermissionRequest(request: PermissionRequest) {
        activity.runOnUiThread {
            val ok = request.resources.filter { res ->
                when (res) {
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE -> has(Manifest.permission.RECORD_AUDIO)
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE -> has(Manifest.permission.CAMERA)
                    else -> true
                }
            }
            if (ok.isEmpty()) request.deny() else request.grant(ok.toTypedArray())
        }
    }

    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: FileChooserParams
    ): Boolean = chooser(filePathCallback, fileChooserParams)

    private fun has(p: String) =
        ContextCompat.checkSelfPermission(activity, p) == PackageManager.PERMISSION_GRANTED
}
