package de.norm.events.scraper.showfenster

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.math.BigDecimal

class TextPriceTest {
    /** Lines of events 22615, 22611, 22625, 22637, 22633 and 22631 (#7976). */
    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Die Höhe des Eintritts ist frei wählbar zwischen 20/15 und 10 € | 10",
            "Der Eintritt ist frei wählbar zwischen 20/16 und 10 €. | 10",
            "Der Eintritt ist frei wählbar zwischen 18/14/ und 9€ | 9",
            "Ihr könnt die Höhe des Eintrittspreises frei wählen zwischen 20/15 und 10 €. | 10",
            "Die Höhe des Eintritts ist frei wählbar zwischen 18/15 und 12 € | 12",
            "Ticketpreise: 18/14/9 - frei wählbar | 9",
            "Eintritt frei wählbar ab 8 €, Beginn 19:30 Uhr | 8"
        ]
    )
    fun `an entry the visitor chooses costs its lowest amount, and the line is the note`(
        line: String,
        lowest: BigDecimal
    ) {
        textPrice("Comedy und Lieder.\n\n$line") shouldBe TextPrice(boxOffice = lowest, note = line)
        isFreeEntry(line) shouldBe false
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Eintritt 15 € im Vorverkauf und 20 € an der Abendkasse",
            "15 € VVK / 20 € AK",
            "VVK 15 € AK 20 €",
            "Vorverkauf: 15 €, Abendkasse: 20 €"
        ]
    )
    fun `a presale and a box-office amount fill both fields, whichever side the label is on`(line: String) {
        textPrice(line) shouldBe TextPrice(presale = BigDecimal("15"), boxOffice = BigDecimal("20"))
    }

    @Test
    fun `a labelled pair with a third amount keeps the line as the note`() {
        val line = "15 € im Vorverkauf, 20 € an der Abendkasse, ermäßigt 12 €"

        textPrice(line) shouldBe TextPrice(presale = BigDecimal("15"), boxOffice = BigDecimal("20"), note = line)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Die Plätze sind frei wählbar, Einlass 18/19 Uhr",
            "Eintritt frei, Buffet 12 €",
            "Mit über 1.200 Auftritten seit 2011"
        ]
    )
    fun `a free seat, a free night and a bare number name no price`(line: String) {
        textPrice(line) shouldBe TextPrice()
    }
}
