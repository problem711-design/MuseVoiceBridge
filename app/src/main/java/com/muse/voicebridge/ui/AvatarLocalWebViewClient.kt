package com.muse.voicebridge.ui

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.muse.voicebridge.data.LocalAvatarFiles
import java.io.ByteArrayInputStream
import java.io.FileInputStream

/**
 * アバター素材（avatars/index.json と avatars/<id>/ 配下）だけを
 * ダウンロード済みローカル素材で応答する WebViewClient。
 *
 * ビューア本体・SSE（/api/events）・音声・再生開始通知は従来通り
 * ブリッジ経由。ローカルに無い素材（未ダウンロードのアバター等）は
 * null を返して通常のブリッジ配信にフォールバックする。
 */
class AvatarLocalWebViewClient(
    private val localFiles: LocalAvatarFiles,
    bridgeBaseUrl: String,
    private val selectedAvatarId: () -> String?
) : WebViewClient() {

    private val bridgeUri: Uri? = runCatching { Uri.parse(bridgeBaseUrl.trim()) }.getOrNull()

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?
    ): WebResourceResponse? {
        if (request == null || request.method != "GET") return null
        val url = request.url ?: return null
        // 別オリジン（外部リンク等）の同名パスを横取りしない
        val bridge = bridgeUri ?: return null
        if (url.scheme != bridge.scheme || url.host != bridge.host ||
            effectivePort(url) != effectivePort(bridge)
        ) {
            return null
        }
        val path = url.path ?: return null
        return runCatching { intercept(path) }.getOrNull()
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val url = request?.url ?: return true
        val bridge = bridgeUri ?: return true
        val sameOrigin = url.scheme == bridge.scheme && url.host == bridge.host &&
            effectivePort(url) == effectivePort(bridge)
        return !sameOrigin
    }

    private fun intercept(path: String): WebResourceResponse? {
        if (LocalAvatarFiles.isIndexPath(path)) {
            // 選択中アバターが未ダウンロードなら配信版 index を使う
            // （ローカル一覧に無いとビューアが別アバターへ倒れてしまうため）
            val selected = selectedAvatarId()
            if (!localFiles.isDownloaded(selected)) return null
            // 合成一覧に選択中が含まれない（宣言破損等）場合も配信へ倒す
            val json = localFiles.indexJson(requiredId = selected) ?: return null
            return response(
                "application/json",
                ByteArrayInputStream(json.toByteArray(Charsets.UTF_8))
            )
        }
        val (avatarId, relPath) = LocalAvatarFiles.parseAvatarAssetPath(path) ?: return null
        val file = localFiles.resolve(avatarId, relPath) ?: return null
        return response(
            LocalAvatarFiles.mimeTypeFor(relPath),
            FileInputStream(file)
        )
    }

    private fun response(mimeType: String, stream: java.io.InputStream): WebResourceResponse {
        val isText = mimeType.startsWith("text/") ||
            mimeType.contains("json") ||
            mimeType.contains("javascript") ||
            mimeType.contains("xml")
        return WebResourceResponse(mimeType, if (isText) "UTF-8" else null, stream).apply {
            responseHeaders = mapOf(
                // ローカル素材の更新（再ダウンロード）を即反映させる
                "Cache-Control" to "no-store",
                "X-Content-Type-Options" to "nosniff"
            )
        }
    }

    /** 明示ポートと既定ポート表記（:443 / :80）の揺れを吸収する。 */
    private fun effectivePort(uri: Uri): Int =
        if (uri.port != -1) uri.port
        else if (uri.scheme == "https") 443 else 80
}
