package com.anas.ai.creative.browser

import android.annotation.SuppressLint
import android.graphics.Color
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.anas.ai.creative.models.CreativeProject
import com.anas.ai.creative.models.ProjectFileLanguage
import com.anas.ai.creative.storage.CreativeProjectStorage
import java.io.ByteArrayInputStream
import java.io.File

/**
 * নিরাপদ ও আইসোলেটেড ইন-অ্যাপ WebView প্রিভিউ ম্যানেজার।
 * নিরাপত্তা ব্যবস্থা:
 * - কোনো `addJavascriptInterface` (Android প্রিভিলেজড ব্রিজ) নেই।
 * - `allowFileAccess = false`, `allowContentAccess = false`, `allowFileAccessFromFileURLs = false`।
 * - শুধুমাত্র `https://creative.local/` সিন্থেটিক অরিজিন থেকে প্রজেক্ট ডিরেক্টরির ভেতরের ফাইল সার্ভ করা হয়।
 * - `generativelanguage.googleapis.com` সহ সংবেদনশীল অরিজিনে নেটওয়ার্ক রিকোয়েস্ট ব্লক করা হয়।
 */
class CreativePreviewManager(
    private val storage: CreativeProjectStorage
) {
    @SuppressLint("SetJavaScriptEnabled")
    fun configureSecureWebView(webView: WebView, project: CreativeProject) {
        webView.setBackgroundColor(Color.parseColor("#070B16"))
        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        @Suppress("DEPRECATION")
        settings.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        settings.allowUniversalAccessFromFileURLs = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.cacheMode = WebSettings.LOAD_NO_CACHE
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true

        val projectDir = File(project.projectDirPath)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val uri = request?.url ?: return null
                val host = uri.host?.lowercase().orEmpty()

                // সংবেদনশীল Gemini API বা ফাইল/কনটেন্ট স্কিম ব্লক করি
                if (host.contains("generativelanguage.googleapis.com")) {
                    return emptyResponse(403, "Forbidden")
                }
                if (uri.scheme == "file" || uri.scheme == "content") {
                    return emptyResponse(403, "Forbidden")
                }

                if (host == VIRTUAL_HOST) {
                    val relPath = uri.path?.trimStart('/').orEmpty().ifBlank { project.entryFile }
                    val safeFile = storage.resolveSafeFile(projectDir, relPath)
                        ?: return emptyResponse(404, "Not Found")
                    if (!safeFile.exists() || !safeFile.isFile) {
                        return emptyResponse(404, "Not Found")
                    }
                    val mime = ProjectFileLanguage.fromPath(safeFile.name).mimeType
                    return WebResourceResponse(
                        mime,
                        "UTF-8",
                        safeFile.inputStream()
                    )
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri: Uri = request?.url ?: return true
                val host = uri.host?.lowercase().orEmpty()
                // শুধুমাত্র প্রজেক্টের ভেতরের নেভিগেশন অনুমতি দিই
                return !(uri.scheme == "https" && host == VIRTUAL_HOST)
            }
        }
    }

    fun loadProject(webView: WebView, project: CreativeProject) {
        configureSecureWebView(webView, project)
        val entry = project.entryFile.trimStart('/')
        webView.loadUrl("https://$VIRTUAL_HOST/$entry")
    }

    fun destroyPreview(webView: WebView?) {
        if (webView == null) return
        try {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.clearHistory()
            webView.destroy()
        } catch (_: Throwable) {}
    }

    private fun emptyResponse(code: Int, reason: String) = WebResourceResponse(
        "text/plain",
        "UTF-8",
        code,
        reason,
        emptyMap(),
        ByteArrayInputStream(ByteArray(0))
    )

    companion object {
        const val VIRTUAL_HOST = "creative.local"
    }
}
