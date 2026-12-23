package com.muse.voicebridge

import com.muse.voicebridge.model.AvatarInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 共有契約（リポジトリ直下 CONTRACT.md / contract.json、正本は MuseLive2D 側）と
 * スマホ側実装の一致を機械で確かめる。契約に触れる変更をしたら両リポジトリの
 * 契約ファイルを両方更新すること（手順は CONTRACT.md）。
 */
class ContractTest {

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            if (File(dir, "contract.json").isFile && File(dir, "CONTRACT.md").isFile) return dir
            dir = dir.parentFile
        }
        error("contract.json / CONTRACT.md が見つからない")
    }

    private val root by lazy { repoRoot() }
    private val contractJson by lazy { File(root, "contract.json").readText() }
    private val contractMd by lazy { File(root, "CONTRACT.md").readText() }

    private fun contractStringArray(key: String): List<String> {
        val body = Regex(""""$key":\s*\[(.*?)\]""", RegexOption.DOT_MATCHES_ALL)
            .find(contractJson)?.groupValues?.get(1) ?: error("$key が contract.json に無い")
        return Regex(""""([^"]+)"""").findAll(body).map { it.groupValues[1] }.toList()
    }

    private fun mainSources(): List<File> =
        File(root, "app/src/main/java").walkTopDown().filter { it.extension == "kt" }.toList()

    /** contract.json の phone 面ルートだけを抜く（他面のパスで合格させない）。 */
    private fun phoneContractPaths(): List<String> {
        // 文字列リテラル内の括弧に惑わされないよう、深さカウンタで "phone" 配列の
        // 開始 '[' から対応する ']' までを正確に切り出す（終端の字下げ・カンマに依存しない）。
        val keyIdx = contractJson.indexOf("\"phone\"")
        require(keyIdx >= 0) { "\"phone\" が contract.json に無い" }
        val start = contractJson.indexOf('[', keyIdx)
        require(start >= 0) { "\"phone\" の配列開始が見つからない" }
        var depth = 0
        var inString = false
        var escaped = false
        var end = -1
        for (i in start until contractJson.length) {
            val c = contractJson[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
            } else if (c == '"') {
                inString = true
            } else if (c == '[' || c == '{') {
                depth++
            } else if (c == ']' || c == '}') {
                depth--
                if (depth == 0) {
                    end = i
                    break
                }
            }
        }
        require(end > start) { "\"phone\" 配列の終端が見つからない" }
        val phoneSection = contractJson.substring(start, end + 1)
        return Regex(""""path":\s*"([^"]+)"""")
            .findAll(phoneSection).map { it.groupValues[1] }.toList()
    }

    @Test
    fun apiPathsUsedByPhone_existInPhoneContract() {
        val contractPaths = phoneContractPaths()
        assertTrue("phone面ルートが読めていない", contractPaths.size >= 15)
        // 契約パス {param} を1セグメントのワイルドカードにした照合
        fun matches(contractPath: String, used: String): Boolean {
            val pattern = contractPath.split('/').joinToString("/") { seg ->
                if (seg.startsWith("{")) "[^/]+" else Regex.escape(seg)
            }
            return Regex("^$pattern$").matches(used)
        }
        val literal = Regex(""""/((?:api|avatar)/[^"]*)"""")
        val used = mainSources().flatMap { f ->
            literal.findAll(f.readText()).map { "/" + it.groupValues[1] }
        }.toSet()
        assertTrue("スマホ側のAPIパスが1つも見つからない", used.isNotEmpty())
        for (path in used) {
            // $baseUrl/api/events・${...}/api/heartbeat 形式とクエリを正規化
            val normalized = path.substringBefore('?')
                .replace(Regex("""\$\{[^}]+}|\$[A-Za-z_][A-Za-z0-9_]*"""), "x")
            val ok = contractPaths.any { cp -> matches(cp, normalized) } ||
                // /avatar/{asset_path:path} 配下の資産パス
                (normalized.startsWith("/avatar/") &&
                    "/avatar/{asset_path:path}" in contractPaths)
            assertTrue("phone契約に無いパスを呼んでいる: $path（CONTRACT.md/contract.json を両リポジトリ更新すること）", ok)
        }
    }

    @Test
    fun phoneNativeCalls_allPresentInSources() {
        // 逆方向: 契約が「スマホが呼ぶ」と言うパスが実装から消えていないこと。
        // セグメント組み立て（listOf("api", "avatars", id)）は末尾セグメントで見る。
        val allSource = mainSources().joinToString("\n") { it.readText() }
        val callsSection = contractJson.substringAfter("\"phone_native_calls\"")
        val callPaths = Regex("""\["(?:GET|POST|PUT|DELETE)",\s*"([^"]+)"\]""")
            .findAll(callsSection).map { it.groupValues[1] }.toList()
        assertTrue("phone_native_calls が読めていない", callPaths.size >= 10)
        for (path in callPaths) {
            val head = path.substringBefore("/{")
            val present = allSource.contains(head) ||
                // listOf("api", "approval", id, "respond") 形式
                path.trim('/').split('/').filter { !it.startsWith("{") }
                    .all { seg -> allSource.contains("\"$seg\"") }
            assertTrue("契約の呼び出しが実装に無い: $path", present)
        }
    }

    @Test
    fun sseEventsHandledByNative_matchContract() {
        val service = File(
            root,
            "app/src/main/java/com/muse/voicebridge/service/MuseBridgeService.kt"
        ).readText()
        // handleSseEvent の when (type) 直下の分岐だけ（字下げ12）を見る。
        // 入れ子の when (state) 等の分岐を拾わないため。
        val fnStart = service.indexOf("private fun handleSseEvent")
        assertTrue("handleSseEvent が見つからない", fnStart >= 0)
        val fnBody = service.substring(fnStart)
        val handled = Regex("""(?m)^ {12}"([a-z_]+)"\s*->""").findAll(fnBody)
            .map { it.groupValues[1] }.toSet()
        assertEquals(contractStringArray("phone_native_sse_handled").toSet(), handled)
        for (event in contractStringArray("phone_native_sse_ignored")) {
            assertTrue("無視するはずのイベントを処理している: $event", event !in handled)
            assertTrue("契約文書にイベントが無い: $event", contractMd.contains("`$event`"))
        }
    }

    @Test
    fun avatarStore_playableCheckCoversCubism() {
        // ブリッジ側 _load_declaration と同じ再生可能判定であること
        // （cubismIndex 方式を落とすと Cubism アバターのモーション解決が壊れる）
        val store = File(
            root,
            "app/src/main/java/com/muse/voicebridge/data/AvatarStore.kt"
        ).readText()
        assertTrue(store.contains("opt(\"cubismIndex\")"))
        assertTrue(store.contains("\"frames\""))
    }

    @Test
    fun avatarInfo_resolveMotionFollowsFallbacks() {
        val avatar = AvatarInfo(
            id = "haru-greeter",
            label = "ハル（受付）",
            motions = listOf("haru-idle", "haru-m03"),
            fallbacks = mapOf("thinking" to "haru-m03", "wave" to "thinking")
        )
        assertEquals("haru-m03", avatar.resolveMotion("haru-m03"))
        assertEquals("haru-m03", avatar.resolveMotion("thinking"))
        assertEquals("haru-m03", avatar.resolveMotion("wave"))
        assertNull(avatar.resolveMotion("peace-chest"))
    }
}
