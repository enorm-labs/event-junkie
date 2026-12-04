package de.norm.events.common

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class DescriptionMarkupTest {
    @Test
    fun `strips a heading line start, bold and italic, and keeps every word and break`() {
        stripMarkup("## Aquabahn\nThe **electro** series, _since 2016_.\n\n## Mechatronica\nLabel and collective.") shouldBe
            "Aquabahn\nThe electro series, since 2016.\n\nMechatronica\nLabel and collective."
    }

    @Test
    fun `strips nested emphasis either way round`() {
        stripMarkup("**_both_** and _**both**_") shouldBe "both and both"
    }

    @Test
    fun `leaves underscores and asterisks that are not a marker pair`() {
        listOf(
            "file_name and snake_case_word",
            "________________",
            "Tickets ** limited",
            "2*3**4 = 24",
            "a lone _ underscore",
            "_ spaced _ and ** spaced **",
            "##NoSpace and # one hash"
        ).forEach { stripMarkup(it) shouldBe it }
    }

    @Test
    fun `each pair is the shortest one, so two spans on a line stay two`() {
        stripMarkup("**a** and **b**, _c_ and _d_") shouldBe "a and b, c and d"
    }

    @Test
    fun `a marker pair never spans a line break`() {
        stripMarkup("_open\nclose_") shouldBe "_open\nclose_"
    }

    @Test
    fun `counts headings, bold and italic spans`() {
        DescriptionMarkup.counts("## A\n**b** _c_ **_d_**\n## E") shouldBe DescriptionMarkup.Counts(headings = 2, bold = 2, italic = 2)
        DescriptionMarkup.counts("plain text, file_name") shouldBe DescriptionMarkup.Counts(0, 0, 0)
    }

    @Test
    fun `a null description stays null`() {
        stripMarkupOrNull(null) shouldBe null
    }
}
