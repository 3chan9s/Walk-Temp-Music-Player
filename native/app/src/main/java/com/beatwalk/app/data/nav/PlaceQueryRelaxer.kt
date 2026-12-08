package com.beatwalk.app.data.nav

import java.text.Normalizer

/**
 * 検索しても見つからなかった言葉を、見つかりやすい言葉に言い換える。
 *
 * OpenStreetMap の検索（Nominatim）は、日本語の言葉がくっついていると見つけられないことが多い
 * （「渋谷ハチ公前」は見つからず、「渋谷 ハチ公」なら見つかる）。また店舗名（branch）は検索の対象外で、
 * 「スターバックス ロースタリー」は見つからないが、「スターバックス」で探すと店舗名が「リザーブ ロースタリー」の店が出てくる。
 * そこで
 * 1. 「前」「付近」などの末尾を外し、漢字とカタカナの境目・「東口のスタバ」の「の」で区切った言葉
 * 2. 区切った言葉をひとつずつ（後ろの言葉から: 「新宿駅東口のスタバ」→「スタバ」→「新宿駅東口」）
 * の順に候補を作る。2 では外した言葉を [Candidate.rest] に入れ、呼び出し側はそれを店舗名・住所に含む結果を優先する。
 */
object PlaceQueryRelaxer {
    /** 1 回の検索で試す言い換えの最大数（Nominatim の利用規約: 少量の利用） */
    const val MAX_CANDIDATES = 4

    /** @param rest 探す言葉から外した言葉（結果の名前・店舗名・住所に含まれていれば、より当てはまる） */
    data class Candidate(val query: String, val rest: List<String> = emptyList())

    private val TRAILING = listOf("の近く", "の辺り", "のあたり", "あたり", "辺り", "付近", "周辺", "近辺", "前")

    fun candidates(query: String): List<Candidate> {
        val original = normalize(query)
        val spaced = spaceOut(stripTrailing(original))
        val words = spaced.split(' ').filter { it.isNotBlank() }
        val list = buildList {
            add(Candidate(spaced))
            if (words.size > 1) words.reversed().forEach { w -> add(Candidate(w, words - w)) }
        }
        return list
            .filter { it.query.isNotEmpty() && it.query != original && it.query.length >= 2 }
            .distinctBy { it.query }
            .take(MAX_CANDIDATES)
    }

    /** 名前・住所に、外した言葉がすべて含まれるか（空白・全角半角・大文字小文字を無視） */
    fun containsAll(text: String, words: List<String>): Boolean {
        val t = compact(text)
        return words.all { t.contains(compact(it)) }
    }

    private fun compact(s: String) = normalize(s).replace(" ", "").lowercase()

    private fun normalize(q: String) =
        Normalizer.normalize(q, Normalizer.Form.NFKC).trim().replace(Regex("\\s+"), " ")

    private fun stripTrailing(q: String): String {
        for (t in TRAILING) {
            if (q.endsWith(t) && q.length - t.length >= 2) return q.removeSuffix(t).trim()
        }
        return q
    }

    /** 漢字・ひらがな → カタカナ・英字 の境目と、「東口のスタバ」の「の」（後ろがカタカナ・英字）で区切る */
    private fun spaceOut(q: String): String {
        val out = StringBuilder()
        for (i in q.indices) {
            val c = q[i]
            val prev = q.getOrNull(i - 1)
            val next = q.getOrNull(i + 1)
            if (c == 'の' && prev != null && next != null && isKanaOrLatin(next) && !isKatakana(prev)) {
                out.append(' ')
                continue
            }
            if (prev != null && (isKanji(prev) || isHiragana(prev)) && isKanaOrLatin(c)) out.append(' ')
            out.append(c)
        }
        return out.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun script(c: Char) = Character.UnicodeScript.of(c.code)
    private fun isKanji(c: Char) = script(c) == Character.UnicodeScript.HAN
    private fun isHiragana(c: Char) = script(c) == Character.UnicodeScript.HIRAGANA
    private fun isKatakana(c: Char) = script(c) == Character.UnicodeScript.KATAKANA || c == 'ー'
    private fun isKanaOrLatin(c: Char) = isKatakana(c) || c in 'A'..'Z' || c in 'a'..'z'
}
