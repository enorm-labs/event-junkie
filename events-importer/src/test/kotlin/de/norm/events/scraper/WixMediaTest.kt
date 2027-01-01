package de.norm.events.scraper

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class WixMediaTest {
    @Test
    fun `resizes a bare Wix original to fit 1600 pixels`() {
        wixFitImage("https://static.wixstatic.com/media/d67bd8_eaffdb2edab94e2dad62b43e8964a7fc~mv2.jpg") shouldBe
            "https://static.wixstatic.com/media/d67bd8_eaffdb2edab94e2dad62b43e8964a7fc~mv2.jpg" +
            "/v1/fit/w_1600,h_1600,q_90/d67bd8_eaffdb2edab94e2dad62b43e8964a7fc~mv2.jpg"
    }

    @Test
    fun `resizes a transform with a side over 1600 pixels`() {
        listOf(
            "fill/w_6300,h_8910,al_c,q_90",
            "fill/w_1347,h_1900,al_c,q_90",
            "fit/w_2500,h_1330,al_c",
            "fill/al_c,w_1601,h_1600",
            "fill/w_99999999999,h_100"
        ).forEach { wixFitImage(wixTransformed(it)) shouldBe wixFitted(FILE) }
    }

    @Test
    fun `keeps a transform of at most 1600 pixels`() {
        listOf(
            "fill/w_567,h_802,al_c,q_85",
            "fill/w_1600,h_1600,al_c,q_90",
            "fit/w_1600,h_1600,q_90"
        ).map(::wixTransformed).forEach { wixFitImage(it) shouldBe it }
    }

    @Test
    fun `keeps a chained crop`() {
        val cropped = wixTransformed("crop/x_0,y_0,w_3000,h_2000/fill/w_600,h_400,al_c")

        wixFitImage(cropped) shouldBe cropped
    }

    @Test
    fun `keeps a URL on another host`() {
        wixFitImage("https://lh3.googleusercontent.com/d/1abc") shouldBe "https://lh3.googleusercontent.com/d/1abc"
        wixFitImage("https://example.de/media/poster.jpg") shouldBe "https://example.de/media/poster.jpg"
    }

    @Test
    fun `keeps a Wix URL with a query`() {
        wixFitImage("https://static.wixstatic.com/media/f2ae2b_ab~mv2.png?token=1") shouldBe
            "https://static.wixstatic.com/media/f2ae2b_ab~mv2.png?token=1"
    }

    @Test
    fun `reads a Wix media reference as its static URL`() {
        wixImageUrl("wix:image://v1/f2ae2b_ab~mv2.png/Flyer%201.png#originWidth=1080&originHeight=1350") shouldBe
            wixFitted("f2ae2b_ab~mv2.png")
        wixImageUrl("wix:vector://v1/x.svg/y").shouldBeNull()
    }

    private fun wixTransformed(transform: String) = "https://static.wixstatic.com/media/$FILE/v1/$transform/$FILE"

    private companion object {
        const val FILE = "d67bd8_eaffdb2edab94e2dad62b43e8964a7fc~mv2.jpg"
    }
}
