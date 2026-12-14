package com.muse.voicebridge

import com.muse.voicebridge.data.LocalAvatarFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalAvatarFilesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun makeAvatar(root: File, id: String): File {
        val dir = File(root, id)
        File(dir, "motions").mkdirs()
        File(dir, "avatar.json").writeText("""{"id":"$id","label":"テスト","motions":{}}""")
        File(dir, "base-noarms.png").writeBytes(byteArrayOf(1, 2, 3))
        File(dir, "motions/salute_1.png").writeBytes(byteArrayOf(4, 5))
        return dir
    }

    @Test
    fun parseAvatarAssetPath_extractsIdAndRelPath() {
        assertEquals(
            "operator-01" to "motions/salute_1.png",
            LocalAvatarFiles.parseAvatarAssetPath("/avatar/avatars/operator-01/motions/salute_1.png")
        )
        assertEquals(
            "operator-01" to "avatar.json",
            LocalAvatarFiles.parseAvatarAssetPath("/avatar/avatars/operator-01/avatar.json")
        )
        assertNull(LocalAvatarFiles.parseAvatarAssetPath("/avatar/avatars/index.json"))
        assertNull(LocalAvatarFiles.parseAvatarAssetPath("/avatar/model.iki"))
        assertNull(LocalAvatarFiles.parseAvatarAssetPath("/api/events"))
        assertNull(LocalAvatarFiles.parseAvatarAssetPath("/avatar/avatars/UPPER/x.png"))
        assertNull(LocalAvatarFiles.parseAvatarAssetPath("/avatar/avatars/operator-01/"))
    }

    @Test
    fun resolve_returnsLocalFileOnlyWhenDownloaded() {
        val root = tmp.newFolder("avatars")
        makeAvatar(root, "operator-01")
        val files = LocalAvatarFiles(root)
        assertTrue(files.isDownloaded("operator-01"))
        assertFalse(files.isDownloaded("other-01"))
        assertFalse(files.isDownloaded(null))
        assertEquals(
            "salute_1.png",
            files.resolve("operator-01", "motions/salute_1.png")?.name
        )
        // 未ダウンロード・存在しないファイルは null（配信へフォールバック）
        assertNull(files.resolve("other-01", "motions/salute_1.png"))
        assertNull(files.resolve("operator-01", "motions/missing.png"))
    }

    @Test
    fun resolve_rejectsTraversalAndBadIds() {
        val root = tmp.newFolder("avatars")
        makeAvatar(root, "operator-01")
        File(root, "secret.txt").writeText("x")
        val files = LocalAvatarFiles(root)
        assertNull(files.resolve("operator-01", "../secret.txt"))
        assertNull(files.resolve("operator-01", "motions/../../secret.txt"))
        assertNull(files.resolve("operator-01", "/etc/passwd"))
        assertNull(files.resolve("../operator-01", "avatar.json"))
        assertNull(files.resolve("operator-01", ""))
    }

    @Test
    fun downloadedIds_ignoresWorkDirsAndMissingDeclaration() {
        val root = tmp.newFolder("avatars")
        makeAvatar(root, "operator-01")
        File(root, ".tmp-operator-01-abc").mkdirs()
        File(root, "no-decl").mkdirs()
        val files = LocalAvatarFiles(root)
        assertEquals(setOf("operator-01"), files.downloadedIds())
    }

    @Test
    fun mimeTypeFor_knownExtensions() {
        assertEquals("image/png", LocalAvatarFiles.mimeTypeFor("motions/a.png"))
        assertEquals("application/json", LocalAvatarFiles.mimeTypeFor("avatar.json"))
        assertEquals("application/octet-stream", LocalAvatarFiles.mimeTypeFor("model.iki"))
    }
}
