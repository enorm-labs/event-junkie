package de.norm.events.scraper

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class MathAlphanumericMarkupTest {
    @Test
    fun `writes a run of fake bold letters as one bold span, across its spaces and punctuation`() {
        mathAlphanumericsAsMarkup("𝗖𝗼𝗺𝗲 𝗮𝗹𝗼𝗻𝗴 -> 𝘀𝗶𝗴𝗻 𝘂𝗽 -> 𝗽𝗹𝗮𝘆! Then") shouldBe "**Come along -> sign up -> play**! Then"
    }

    @Test
    fun `writes italic and bold italic letters as their spans`() {
        // Event 5123 at Neue Zukunft.
        mathAlphanumericsAsMarkup("𝙇𝙚𝙢𝙤𝙣𝙜𝙧𝙖𝙗, 𝘾𝙑 𝙑𝙞𝙨𝙞𝙤𝙣 & 𝘽𝙡𝙞𝙩𝙯𝙚𝙧,\n𝘈𝘯𝘰𝘵𝘩𝘦𝘳 𝘒𝘪𝘯𝘥 𝘰𝘧 𝘍𝘳𝘦𝘦𝘥𝘰𝘮 EP Release") shouldBe
            "**_Lemongrab, CV Vision & Blitzer_**,\n_Another Kind of Freedom_ EP Release"
    }

    @Test
    fun `keeps an asterisk inside a run, and folds a run plain that a letter or a marker touches`() {
        mathAlphanumericsAsMarkup("𝗯𝘂𝘁 𝗙𝗟𝗜𝗡𝗧𝗔* 𝘁𝗼 𝘁𝗵𝗲 𝗱𝗲𝗰𝗸𝘀 - bring") shouldBe "**but FLINTA* to the decks** - bring"
        mathAlphanumericsAsMarkup("𝗙𝗟𝗜𝗡𝗧𝗔* only") shouldBe "FLINTA* only"
        mathAlphanumericsAsMarkup("𝗘𝘃𝗲𝗿𝘆𝗼𝗻𝗲s") shouldBe "Everyones"
    }

    @Test
    fun `folds the styles that carry no stress, and leaves a text without math letters as it is`() {
        mathAlphanumericsAsMarkup("𝒥𝒦 and 𝚌𝚘𝚍𝚎") shouldBe "JK and code"
        mathAlphanumericsAsMarkup("2 m² **bold**") shouldBe "2 m² **bold**"
    }
}
