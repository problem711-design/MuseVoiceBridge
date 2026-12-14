package com.muse.voicebridge.speech

import java.text.Normalizer
import java.util.Locale

/**
 * ハンズフリーが自分の再生音声を拾う「自己拾い」判定（純粋ロジック、Android非依存）。
 *
 * 直近に再生した発話テキストと認識結果を正規化して比べ、高い類似のときだけ
 * 自己拾いとみなす。先輩の発話を誤って捨てないことを優先し、閾値は保守的に置く:
 * - 正規化後4文字未満の認識結果（相槌等）は類似判定では捨てない
 *   （2文字以下の破棄は HandsFreeController 側の既存ルールが担当）
 * - 包含は短い側/長い側 >= 0.65 のときだけ（「ありがとう」対
 *   「ありがとうございます」のような部分一致では捨てない）
 * - それ以外は bigram Dice >= 0.75 または編集距離類似度 >= 0.80、
 *   かつ長さ比 >= 0.70 のときだけ
 *
 * 発話テキストは文・節に割ってからも比べる。字幕が複数文まとめて届いても、
 * そのうち1文だけを拾った認識結果を検出できるようにするため。
 */
object EchoGuard {

    const val MIN_RECOGNIZED_LENGTH = 4
    const val CONTAINMENT_MIN_RATIO = 0.65
    const val DICE_MIN = 0.75
    const val EDIT_SIMILARITY_MIN = 0.80
    const val LENGTH_RATIO_MIN = 0.70

    private val segmentSplitter = Regex("[。．.!！?？、,，;；:：\\n\\r]+")

    /**
     * 比較用正規化: NFKC、英字小文字化、カタカナ→ひらがな、
     * 空白・句読点・記号の除去。漢字/ひらがな表記の違いまでは吸収しない。
     */
    fun normalize(text: String): String {
        // 端末ロケール依存（トルコ語の I 等）で判定が変わらないよう ROOT 固定
        val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val sb = StringBuilder(nfkc.length)
        for (ch in nfkc) {
            val c = if (ch in 'ァ'..'ヶ') (ch.code - 0x60).toChar() else ch
            if (c.isLetterOrDigit()) sb.append(c)
        }
        return sb.toString()
    }

    /** 認識結果が直近の自分の発話の自己拾いらしいか。 */
    fun isSelfEcho(recognized: String, recentSpokenTexts: List<String>): Boolean {
        val rec = normalize(recognized)
        if (rec.length < MIN_RECOGNIZED_LENGTH) return false
        return recentSpokenTexts.any { spoken -> isEchoOf(rec, spoken) }
    }

    private fun isEchoOf(normalizedRecognized: String, spokenText: String): Boolean {
        val candidates = buildList {
            add(normalize(spokenText))
            spokenText.split(segmentSplitter).forEach { add(normalize(it)) }
        }
        return candidates.any { candidate ->
            candidate.length >= MIN_RECOGNIZED_LENGTH &&
                isSimilar(normalizedRecognized, candidate)
        }
    }

    private fun isSimilar(a: String, b: String): Boolean {
        val minLen = minOf(a.length, b.length)
        val maxLen = maxOf(a.length, b.length)
        val lengthRatio = minLen.toDouble() / maxLen.toDouble()

        if ((a.contains(b) || b.contains(a)) && lengthRatio >= CONTAINMENT_MIN_RATIO) {
            return true
        }
        if (lengthRatio < LENGTH_RATIO_MIN) return false
        if (bigramDice(a, b) >= DICE_MIN) return true
        return editSimilarity(a, b) >= EDIT_SIMILARITY_MIN
    }

    /**
     * bigram Dice（多重カウント版）。集合ベースだと「あああ…」のように
     * 同じ bigram が繰り返される文同士で、出現回数の偏りが違っても
     * 類似度が過大に出るため、共通数は min(出現回数) の合計で数える。
     */
    private fun bigramDice(a: String, b: String): Double {
        if (a.length < 2 || b.length < 2) return if (a == b) 1.0 else 0.0
        val aCounts = HashMap<String, Int>(a.length)
        for (i in 0 until a.length - 1) {
            val gram = a.substring(i, i + 2)
            aCounts[gram] = (aCounts[gram] ?: 0) + 1
        }
        val bCounts = HashMap<String, Int>(b.length)
        for (i in 0 until b.length - 1) {
            val gram = b.substring(i, i + 2)
            bCounts[gram] = (bCounts[gram] ?: 0) + 1
        }
        var common = 0
        for ((gram, aCount) in aCounts) {
            val bCount = bCounts[gram] ?: continue
            common += minOf(aCount, bCount)
        }
        return 2.0 * common / ((a.length - 1) + (b.length - 1))
    }

    private fun editSimilarity(a: String, b: String): Double {
        val maxLen = maxOf(a.length, b.length)
        if (maxLen == 0) return 1.0
        // 認識結果・発話文は短いので素朴なDPで十分。異常に長い入力は
        // 先頭だけ見て計算量を抑える（その場合の類似度は保守的に低く出る）。
        val x = if (a.length > MAX_EDIT_LENGTH) a.substring(0, MAX_EDIT_LENGTH) else a
        val y = if (b.length > MAX_EDIT_LENGTH) b.substring(0, MAX_EDIT_LENGTH) else b
        var prev = IntArray(y.length + 1) { it }
        var curr = IntArray(y.length + 1)
        for (i in 1..x.length) {
            curr[0] = i
            for (j in 1..y.length) {
                val cost = if (x[i - 1] == y[j - 1]) 0 else 1
                curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return 1.0 - prev[y.length].toDouble() / maxLen.toDouble()
    }

    private const val MAX_EDIT_LENGTH = 200
}
