package com.muse.voicebridge.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * ダウンロード済みアバターパッケージ（filesDir/avatars/<id>/）の
 * ローカル再生用ファイル解決。
 *
 * ビューア（ブリッジ配信の WebView）は
 *   /avatar/avatars/index.json
 *   /avatar/avatars/<id>/avatar.json
 *   /avatar/avatars/<id>/motions/<...>.png
 * を取得する。これらを WebViewClient で横取りしてローカル素材を返すことで、
 * 回線越しの素材読み込みを無くす。ビューア本体（HTML/JS）と
 * SSE・音声まわりは従来通りブリッジ経由なので、仕様は配信版と同一。
 * ローカルに無いものは null を返し、呼び出し側がブリッジ配信へ
 * フォールバックする（壊れないこと優先）。
 */
class LocalAvatarFiles(private val root: File) {

    fun downloadedIds(): Set<String> {
        val dirs = root.listFiles { f -> f.isDirectory } ?: return emptySet()
        // .tmp-* / .bak-* 等の作業ディレクトリを誤認しないよう ID 形式で絞る
        return dirs
            .filter { AVATAR_ID_REGEX.matches(it.name) && File(it, "avatar.json").isFile }
            .map { it.name }
            .toSet()
    }

    fun isDownloaded(avatarId: String?): Boolean =
        avatarId != null && avatarId in downloadedIds()

    /**
     * /avatar/avatars/<id>/<relPath> に対応するローカルファイル。
     * 未ダウンロード・不正パス・存在しない場合は null（配信へフォールバック）。
     */
    fun resolve(avatarId: String, relPath: String): File? {
        if (!AVATAR_ID_REGEX.matches(avatarId)) return null
        if (relPath.isBlank()) return null
        if (relPath.split('/', '\\').any { it.isEmpty() || it == "." || it == ".." }) return null
        val avatarDir = File(root, avatarId)
        if (!File(avatarDir, "avatar.json").isFile) return null
        val target = File(avatarDir, relPath).canonicalFile
        val base = avatarDir.canonicalFile
        if (!target.path.startsWith(base.path + File.separator)) return null
        return target.takeIf { it.isFile }
    }

    /**
     * ダウンロード済みアバターだけの一覧を、ビューアが読む
     * avatars/index.json 形式で合成する。1体も無ければ null。
     * 宣言が読めないアバターは一覧から外す（配信版の index に任せる）。
     * [requiredId] が合成結果に含まれない場合も null を返す
     * （選択中アバターが一覧に無いとビューアが別アバターへ倒れるため、
     *  その場合は配信版 index にフォールバックさせる）。
     */
    fun indexJson(requiredId: String? = null): String? {
        val entries = JSONArray()
        var requiredIncluded = requiredId == null
        for (id in downloadedIds().sorted()) {
            val decl = runCatching {
                JSONObject(File(root, "$id/avatar.json").readText())
            }.getOrNull() ?: continue
            if (decl.optString("id", "") != id) continue
            val motions = decl.optJSONObject("motions")
            val motionIds = JSONArray()
            if (motions != null) {
                val keys = motions.keys()
                while (keys.hasNext()) motionIds.put(keys.next())
            }
            entries.put(
                JSONObject()
                    .put("id", id)
                    .put("label", decl.optString("label", id))
                    .put("motions", motionIds)
            )
            if (id == requiredId) requiredIncluded = true
        }
        if (entries.length() == 0 || !requiredIncluded) return null
        return JSONObject()
            .put("schema", 1)
            .put("avatars", entries)
            .toString()
    }

    companion object {
        val AVATAR_ID_REGEX = Regex("^[a-z0-9][a-z0-9-]{0,31}$")

        /**
         * ビューア資産パスからアバター素材の相対パスを取り出す。
         * "/avatar/avatars/operator-01/motions/salute_1.png"
         *   -> "operator-01" to "motions/salute_1.png"
         * index.json 自体と対象外パスは null。
         */
        fun parseAvatarAssetPath(path: String): Pair<String, String>? {
            val prefix = "/avatar/avatars/"
            if (!path.startsWith(prefix)) return null
            val rest = path.removePrefix(prefix)
            if (rest == "index.json") return null
            val slash = rest.indexOf('/')
            if (slash <= 0 || slash == rest.length - 1) return null
            val id = rest.substring(0, slash)
            val rel = rest.substring(slash + 1)
            if (!AVATAR_ID_REGEX.matches(id)) return null
            return id to rel
        }

        fun isIndexPath(path: String): Boolean = path == "/avatar/avatars/index.json"

        fun mimeTypeFor(path: String): String = when {
            path.endsWith(".png", ignoreCase = true) -> "image/png"
            path.endsWith(".jpg", ignoreCase = true) ||
                path.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
            path.endsWith(".webp", ignoreCase = true) -> "image/webp"
            // SVG はスクリプトを含み得るため同一オリジンで実行させない。
            // アバター素材に SVG は想定していないので octet-stream で返す
            path.endsWith(".svg", ignoreCase = true) -> "application/octet-stream"
            path.endsWith(".json", ignoreCase = true) -> "application/json"
            else -> "application/octet-stream"
        }
    }
}
