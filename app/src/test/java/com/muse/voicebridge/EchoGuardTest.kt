package com.muse.voicebridge

import com.muse.voicebridge.bus.BridgeEventBus
import com.muse.voicebridge.speech.EchoGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EchoGuardTest {

    // --- 自己拾いとして捨てるべきもの ---

    @Test
    fun exactEcho_observedCase_isDiscarded() {
        // 2026-12-14 実機観測: 自分の「お疲れ様です 先輩」を拾って自己入力した
        assertTrue(EchoGuard.isSelfEcho("お疲れ様です 先輩", listOf("お疲れ様です、先輩。")))
    }

    @Test
    fun partialEcho_tailOfSentence_isDiscarded() {
        assertTrue(EchoGuard.isSelfEcho("疲れ様です先輩", listOf("お疲れ様です、先輩。")))
        assertTrue(EchoGuard.isSelfEcho("お疲れ様です", listOf("お疲れ様です、先輩。")))
    }

    @Test
    fun echoOfOneSentenceInLongSubtitle_isDiscarded() {
        val subtitle = "了解しました、先輩。次の作業に移ります。"
        assertTrue(EchoGuard.isSelfEcho("了解しました先輩", listOf(subtitle)))
        assertTrue(EchoGuard.isSelfEcho("次の作業に移ります", listOf(subtitle)))
    }

    @Test
    fun katakanaAndPunctuationDifferences_areNormalized() {
        assertEquals("おつかれさまです", EchoGuard.normalize("オツカレサマです！"))
        // 漢字/カタカナ表記差があっても全体がほぼ一致すれば拾う
        assertTrue(
            EchoGuard.isSelfEcho(
                "ありがとうございますセンパイ",
                listOf("ありがとうございます、先輩")
            )
        )
        assertTrue(
            EchoGuard.isSelfEcho("オッケーです先輩", listOf("おっけーです、先輩。"))
        )
    }

    @Test
    fun oneCharMisrecognition_isDiscarded() {
        assertTrue(
            EchoGuard.isSelfEcho("ありがとうございましだ先輩", listOf("ありがとうございました、先輩。"))
        )
    }

    // --- 先輩の発話として通すべきもの ---

    @Test
    fun differentUtterance_isNotDiscarded() {
        val spoken = listOf("お疲れ様です、先輩。")
        assertFalse(EchoGuard.isSelfEcho("先輩、今日の予定は？", spoken))
        assertFalse(EchoGuard.isSelfEcho("今日は疲れたな", spoken))
        assertFalse(EchoGuard.isSelfEcho("明日の天気を調べて", spoken))
    }

    @Test
    fun shortAcknowledgements_areNotDiscarded() {
        val spoken = listOf("うん、分かったよ先輩。", "はい、了解です。")
        assertFalse(EchoGuard.isSelfEcho("うん", spoken))
        assertFalse(EchoGuard.isSelfEcho("はい", spoken))
        assertFalse(EchoGuard.isSelfEcho("分かった", spoken))
    }

    @Test
    fun partialOverlapWithLowRatio_isNotDiscarded() {
        // 「ありがとう」と言い返しただけでは捨てない
        assertFalse(EchoGuard.isSelfEcho("ありがとう", listOf("ありがとうございます。")))
        // 区切りなしの長い発話に対して冒頭だけの一致では捨てない。
        // なお読点で切れた節とほぼ一致する言い返しは自己拾いとして一度捨てる
        // （破棄ログが出て、15秒以内の同一文の言い直しは通る）。
        assertFalse(
            EchoGuard.isSelfEcho(
                "おはようございます",
                listOf("おはようございます先輩今日もよろしくお願いします")
            )
        )
    }

    @Test
    fun repeatedBigramsWithDifferentCounts_areNotDiscarded() {
        // bigram の集合は同じ（ああ/あい/いあ）でも出現回数の偏りが
        // まったく違う文。集合ベース Dice では 1.0 になり誤って捨てていた。
        assertFalse(
            EchoGuard.isSelfEcho(
                "ああああああいあ",
                listOf("いいいいいいあい")
            )
        )
        // 同じ繰り返し文そのものの自己拾いは従来どおり捨てる
        assertTrue(
            EchoGuard.isSelfEcho(
                "ああああああいあ",
                listOf("ああああああいあ")
            )
        )
    }

    @Test
    fun noRecentSpokenText_isNotDiscarded() {
        assertFalse(EchoGuard.isSelfEcho("お疲れ様です先輩", emptyList()))
        assertFalse(EchoGuard.isSelfEcho("", listOf("お疲れ様です、先輩。")))
    }

    // --- 直近発話レジストリ（BridgeEventBus） ---

    @Test
    fun recentSpokenTexts_expireAfterWindowAndDedupe() {
        val base = 1_000_000L
        BridgeEventBus.recordSpokenText("テスト発話その一です", base)
        BridgeEventBus.recordSpokenText("テスト発話その一です", base + 5_000L)
        BridgeEventBus.recordSpokenText("テスト発話その二です", base + 6_000L)

        val within = BridgeEventBus.recentSpokenTexts(nowMs = base + 10_000L)
        assertEquals(1, within.count { it == "テスト発話その一です" })
        assertTrue("テスト発話その二です" in within)

        val afterWindow = BridgeEventBus.recentSpokenTexts(
            nowMs = base + 5_000L + BridgeEventBus.SPOKEN_TEXT_WINDOW_MS + 1L
        )
        assertFalse("テスト発話その一です" in afterWindow)
    }
}
