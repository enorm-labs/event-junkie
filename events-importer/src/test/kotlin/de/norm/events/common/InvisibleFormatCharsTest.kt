package de.norm.events.common

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class InvisibleFormatCharsTest {
    @Test
    fun `withoutInvisibleFormatChars removes zero-width characters and the soft hyphen`() {
        "Miro⁠ Pa­jic​".withoutInvisibleFormatChars() shouldBe "Miro Pajic"
    }

    @Test
    fun `withoutControlChars removes every C0 control character but the line breaks and the tab, and DEL`() {
        val removed = ((0x00..0x08) + 0x0B + 0x0C + (0x0E..0x1F) + 0x7F).map { it.toChar() }.joinToString("")

        "Live${removed}Dance-Act".withoutControlChars() shouldBe "LiveDance-Act"
    }

    @Test
    fun `withoutControlChars keeps a line feed, a carriage return and a tab`() {
        val text = "Erster Absatz\tmit Tab\r\n\nZweiter Absatz"

        text.withoutControlChars() shouldBe text
    }
}
