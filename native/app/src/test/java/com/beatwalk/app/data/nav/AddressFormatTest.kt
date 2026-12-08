package com.beatwalk.app.data.nav

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AddressFormatTest {
    @Test
    fun reordersJapaneseAddressFromLargeToSmall() {
        assertEquals(
            "〒160-0022 東京都新宿区新宿三丁目1",
            AddressFormat.japanese("セブン-イレブン, 1, 新宿三丁目, 新宿区, 東京都, 160-0022, 日本", "セブン-イレブン"),
        )
    }

    @Test
    fun worksWithoutPostalCodeOrName() {
        assertEquals("東京都千代田区丸の内", AddressFormat.japanese("丸の内, 千代田区, 東京都, 日本"))
    }

    @Test
    fun leavesForeignAddressAsIs() {
        assertEquals("Paris, France", AddressFormat.japanese("Paris, France", "Eiffel"))
    }
}
