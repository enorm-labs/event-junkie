package de.norm.events.scraper

import de.norm.events.common.ArtistLinkKind
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class ArtistProfileLinksTest {
    @ParameterizedTest
    @CsvSource(
        "http://Instagram.com/bergen.jonathan, INSTAGRAM, https://www.instagram.com/bergen.jonathan/",
        "https://www.instagram.com/marian.tone/?hl=de, INSTAGRAM, https://www.instagram.com/marian.tone/",
        "https://soundcloud.com/1mlove1?fbclid=IwAR3, SOUNDCLOUD, https://soundcloud.com/1mlove1",
        "https://m.soundcloud.com/admos, SOUNDCLOUD, https://soundcloud.com/admos",
        "https://samtherapy.bandcamp.com, BANDCAMP, https://samtherapy.bandcamp.com/",
        "https://samtherapy.bandcamp.com/music, BANDCAMP, https://samtherapy.bandcamp.com/",
        "https://open.spotify.com/intl-de/artist/06giUxnJQvrZH9nyQqqN8T?si=31, SPOTIFY, https://open.spotify.com/artist/06giUxnJQvrZH9nyQqqN8T",
        "https://ra.co/dj/benklock, RESIDENT_ADVISOR, https://ra.co/dj/benklock"
    )
    fun `a profile is read in one spelling`(
        url: String,
        kind: ArtistLinkKind,
        normal: String
    ) {
        artistProfileLink(url) shouldBe (kind to normal)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "https://www.instagram.com/p/DAbc123/", "https://soundcloud.com/someone/a-track", "http://on.soundcloud.com/JTptR",
            "https://someone.bandcamp.com/album/first", "https://daily.bandcamp.com", "https://open.spotify.com/album/1", "https://ra.co/events/1",
            "http://www.instagram/emmanuelhubaut", "https://linktr.ee/schilf", "https://notinstagram.com/x", "mailto:w-masked@example.de", "not a url"
        ]
    )
    fun `a post, a track, an album, a short link and any other site are no profile`(url: String) {
        artistProfileLink(url).shouldBeNull()
    }

    @Test
    fun `two profiles of one kind give none of that kind, and one profile linked twice gives it`() {
        artistProfileLinks(listOf("https://instagram.com/a", "https://instagram.com/b")).shouldBeEmpty()
        artistProfileLinks(listOf("https://instagram.com/a", "https://www.instagram.com/A/?hl=de", "https://soundcloud.com/a")) shouldContainExactly
            mapOf(ArtistLinkKind.INSTAGRAM to "https://www.instagram.com/a/", ArtistLinkKind.SOUNDCLOUD to "https://soundcloud.com/a")
    }
}
