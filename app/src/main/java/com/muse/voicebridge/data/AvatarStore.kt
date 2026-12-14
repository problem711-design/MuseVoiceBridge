package com.muse.voicebridge.data

import android.content.Context
import com.muse.voicebridge.api.BridgeApiClient
import com.muse.voicebridge.model.AvatarInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * ブリッジ経由で取得したアバターパッケージのローカル保管。
 * GitHub から直接は引かない（将来リポジトリが非公開化しても
 * スマホ側の対応が不要になるよう、取得元は常に PC ブリッジ）。
 * モーション宣言（使えるモーション＋フォールバック）も一緒に保持し、
 * 宣言に無いモーションは引かない／代替する判定に使う。
 */
class AvatarStore(context: Context) {
    private val root = File(context.filesDir, "avatars")
    private val prefs = context.getSharedPreferences("avatar_store", Context.MODE_PRIVATE)

    /** ローカル再生用: ダウンロード済み素材の解決・一覧合成。 */
    val localFiles = LocalAvatarFiles(root)

    init {
        cleanupStaleWorkingDirs()
    }

    /** 強制終了等で残ったダウンロード作業ディレクトリ (.tmp-* / .bak-*) を掃除する。 */
    private fun cleanupStaleWorkingDirs() {
        runCatching {
            root.mkdirs()
            root.listFiles()
                ?.filter { it.isDirectory && (it.name.startsWith(".tmp-") || it.name.startsWith(".bak-")) }
                ?.forEach { it.deleteRecursively() }
        }
    }

    var selectedAvatarId: String?
        get() = prefs.getString("selected_avatar", null)
        set(value) {
            prefs.edit().putString("selected_avatar", value).apply()
        }

    fun downloadedIds(): Set<String> = localFiles.downloadedIds()

    /** ローカル宣言からモーション解決（無ければフォールバック、無ければ null）。 */
    fun resolveMotion(avatarId: String, motionId: String): String? {
        if (!AVATAR_ID_REGEX.matches(avatarId)) return null
        val declFile = File(root, "$avatarId/avatar.json")
        if (!declFile.isFile) return null
        val decl = runCatching { JSONObject(declFile.readText()) }.getOrNull() ?: return null
        val motions = decl.optJSONObject("motions") ?: JSONObject()
        val fallbacks = decl.optJSONObject("fallbacks") ?: JSONObject()
        val seen = mutableSetOf<String>()
        var current: String? = motionId
        while (current != null && seen.add(current)) {
            // ブリッジ側 _load_declaration と同じ基準: frames が空・不正な
            // モーションは「宣言に無い」扱いにしてフォールバックへ回す
            if (isPlayableMotion(motions, current)) return current
            current = fallbacks.optString(current, "").takeIf { it.isNotBlank() }
        }
        return null
    }

    private fun isPlayableMotion(motions: JSONObject, motionId: String): Boolean {
        val motion = motions.optJSONObject(motionId) ?: return false
        // Cubism方式は frames の代わりに cubismIndex（0以上の整数）を持つ。
        // ブリッジ側 _load_declaration と同じ基準（CONTRACT.md 参照）。
        if (motion.has("cubismIndex") && !motion.isNull("cubismIndex")) {
            val idx = motion.opt("cubismIndex")
            // JSON の 2.0 は Double になる。橋側 isinstance(int) と揃えて弾く
            if ((idx is Int || idx is Long) && idx.toLong() >= 0) {
                return true
            }
        }
        val frames = motion.optJSONArray("frames") ?: return false
        if (frames.length() == 0) return false
        for (i in 0 until frames.length()) {
            val frame = frames.optJSONObject(i) ?: return false
            if (frame.optString("file", "").isBlank()) return false
        }
        return true
    }

    /**
     * パッケージをダウンロードして追加する。全ファイルの SHA-256 を
     * マニフェストと照合し、1つでも合わなければ追加しない。
     * 置換は既存データを退避してから行い、失敗時は元に戻す。
     */
    suspend fun downloadAvatar(baseUrl: String, token: String, avatar: AvatarInfo): Result<Int> =
        // 同一IDの並列ダウンロードで tmp / 置換が衝突しないよう直列化する
        downloadMutex.withLock {
            downloadAvatarLocked(baseUrl, token, avatar)
        }

    private suspend fun downloadAvatarLocked(
        baseUrl: String, token: String, avatar: AvatarInfo
    ): Result<Int> {
        if (!AVATAR_ID_REGEX.matches(avatar.id)) {
            return Result.failure(IllegalStateException("不正なアバターID: ${avatar.id}"))
        }
        val pkg = BridgeApiClient.fetchAvatarPackage(baseUrl, token, avatar.id)
            .getOrElse { return Result.failure(it) }
        if (pkg.id != avatar.id) {
            return Result.failure(
                IllegalStateException("アバターID不一致: 要求 ${avatar.id} / 応答 ${pkg.id}")
            )
        }
        if (pkg.files.map { it.path }.toSet().size != pkg.files.size) {
            return Result.failure(IllegalStateException("マニフェストに重複パスがあります"))
        }
        if (pkg.files.none { it.path == "avatar.json" }) {
            return Result.failure(IllegalStateException("avatar.json がパッケージに含まれていません"))
        }
        cleanupStaleWorkingDirs()
        val tmpDir = File(root, ".tmp-${avatar.id}-${UUID.randomUUID()}")
        val destDir = File(root, avatar.id)
        try {
            tmpDir.mkdirs()
            fun sha256Of(target: File): String {
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(8192)
                target.inputStream().use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read > 0) digest.update(buffer, 0, read)
                    }
                }
                return digest.digest().joinToString("") { "%02x".format(it) }
            }
            val validatedFiles = pkg.files.map { file ->
                // "." / ".." セグメントは URL 組み立て時に別パスへ化けるため弾く
                if (file.path.split('/', '\\').any { it.isEmpty() || it == "." || it == ".." }) {
                    return Result.failure(IllegalStateException("不正なファイルパス: ${file.path}"))
                }
                // パストラバーサル防止: 相対パスが tmpDir の外に出ないこと
                val out = File(tmpDir, file.path).canonicalFile
                if (!out.path.startsWith(tmpDir.canonicalFile.path + File.separator)) {
                    return Result.failure(IllegalStateException("不正なファイルパス: ${file.path}"))
                }
                if (file.size < 0 || file.sha256.isBlank()) {
                    return Result.failure(IllegalStateException("マニフェスト不正: ${file.path}"))
                }
                file to out
            }
            try {
                coroutineScope {
                    val semaphore = Semaphore(4)
                    val mkdirLock = Any()
                    validatedFiles.map { (file, out) ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                synchronized(mkdirLock) {
                                    out.parentFile?.mkdirs()
                                }
                                val existing = File(destDir, file.path).canonicalFile
                                val destPrefix = destDir.canonicalFile.path + File.separator
                                val canReuse = existing.path.startsWith(destPrefix) &&
                                    existing.isFile &&
                                    existing.length() == file.size &&
                                    sha256Of(existing).equals(file.sha256, ignoreCase = true)
                                if (canReuse) {
                                    existing.inputStream().use { input ->
                                        out.outputStream().use { output ->
                                            input.copyTo(output)
                                        }
                                    }
                                    if (out.length() != file.size) {
                                        throw IllegalStateException("サイズ不一致: ${file.path}")
                                    }
                                    if (!sha256Of(out).equals(file.sha256, ignoreCase = true)) {
                                        throw IllegalStateException("ハッシュ不一致: ${file.path}")
                                    }
                                } else {
                                    val (size, sha256) = BridgeApiClient.downloadAvatarFileTo(
                                        baseUrl, token, avatar.id, file.path, out, file.size
                                    ).getOrElse { throw it }
                                    if (size != file.size) {
                                        throw IllegalStateException("サイズ不一致: ${file.path}")
                                    }
                                    if (!sha256.equals(file.sha256, ignoreCase = true)) {
                                        throw IllegalStateException("ハッシュ不一致: ${file.path}")
                                    }
                                }
                            }
                        }
                    }.awaitAll()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return Result.failure(e)
            }
            val count = validatedFiles.size
            // 宣言ファイル自体の ID も要求と一致すること
            val declId = runCatching {
                JSONObject(File(tmpDir, "avatar.json").readText()).optString("id", "")
            }.getOrNull()
            if (declId != avatar.id) {
                return Result.failure(
                    IllegalStateException("avatar.json のID不一致: ${declId ?: "読込不可"}")
                )
            }
            // 既存を退避してから置換し、失敗したら退避を戻す（既存消失防止）
            val backupDir = File(root, ".bak-${avatar.id}-${UUID.randomUUID()}")
            val hadExisting = destDir.exists()
            if (hadExisting && !destDir.renameTo(backupDir)) {
                return Result.failure(IllegalStateException("既存アバターの退避に失敗しました"))
            }
            if (!tmpDir.renameTo(destDir)) {
                if (hadExisting) backupDir.renameTo(destDir)
                return Result.failure(IllegalStateException("アバターの保存に失敗しました"))
            }
            if (hadExisting) backupDir.deleteRecursively()
            if (selectedAvatarId == null) selectedAvatarId = avatar.id
            return Result.success(count)
        } catch (e: CancellationException) {
            throw e
        } finally {
            // 成功時は rename 済みで存在しない。失敗・キャンセル時の残骸を掃除する
            if (tmpDir.exists()) tmpDir.deleteRecursively()
        }
    }

    companion object {
        private val AVATAR_ID_REGEX = LocalAvatarFiles.AVATAR_ID_REGEX
        private val downloadMutex = Mutex()
    }
}
