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
    fun `keeps a Wix URL that already names a transform`() {
        val transformed =
            "https://static.wixstatic.com/media/d67bd8_eaffdb2edab94e2dad62b43e8964a7fc~mv2.jpg" +
                "/v1/fill/w_7518,h_5170,al_c,q_90/d67bd8_eaffdb2edab94e2dad62b43e8964a7fc~mv2.jpg"

        wixFitImage(transformed) shouldBe transformed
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
}
