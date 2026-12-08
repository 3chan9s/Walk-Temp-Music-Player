package com.beatwalk.app.data.nav

/**
 * OpenStreetMap（Nominatim）の住所表記を日本式の並びに直す。
 *
 * Nominatim の display_name は「店名, 番地, 町, 区, 市, 都道府県, 郵便番号, 日本」と小さい単位から並ぶので、
 * 「〒160-0022 東京都新宿区新宿三丁目1」のように大きい単位から並べ直す。
 * 先頭が場所の名前と同じなら除き、国名（日本）は省く。日本以外の住所はそのまま返す。
 */
object AddressFormat {
    private val postalCode = Regex("""^\d{3}-?\d{4}$""")

    fun japanese(displayName: String, placeName: String? = null): String? {
        val parts = displayName.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        if (parts.isEmpty()) return null
        if (parts.last() != "日本") return displayName.takeIf { it != placeName }
        parts.removeAt(parts.lastIndex)
        if (placeName != null && parts.firstOrNull() == placeName) parts.removeAt(0)
        val postal = parts.firstOrNull { postalCode.matches(it) }
        parts.removeAll { postalCode.matches(it) }
        if (parts.isEmpty() && postal == null) return null
        val body = parts.asReversed().joinToString("")
        return listOfNotNull(postal?.let { "〒$it" }, body.ifEmpty { null }).joinToString(" ")
    }
}
