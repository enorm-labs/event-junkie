package de.norm.events.venue

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class VenueCharacterTagTest {
    @Test
    fun `fromSlug resolves every tag by its slug`() {
        VenueCharacterTag.entries.forEach { tag -> VenueCharacterTag.fromSlug(tag.slug) shouldBe tag }
    }

    @Test
    fun `fromSlug is null for an unknown or absent slug`() {
        VenueCharacterTag.fromSlug("open-air").shouldBeNull()
        VenueCharacterTag.fromSlug(null).shouldBeNull()
    }

    @Test
    fun `slugs are unique and the frontend's order is the declaration order`() {
        // `lib/venueCharacters.ts` type-checks against this enum through the OpenAPI document; the order it keeps by hand.
        VenueCharacterTag.entries.map { it.slug }.shouldContainExactly(
            "queer",
            "sex-positive",
            "diy-collective",
            "awareness-team",
            "safer-space-policy",
            "quiet-room",
            "all-gender-toilets",
            "free-water",
            "smoke-free",
            "dress-code",
            "fetish-dress-code",
            "no-photo-policy",
            "cash-only",
            "wheelchair-accessible",
            "partly-wheelchair-accessible",
            "not-wheelchair-accessible",
            "lift",
            "accessible-toilet",
            "wheelchair-spaces",
            "disabled-parking",
            "hearing-loop",
            "assistance-dogs",
            "free-companion"
        )
    }

    @Test
    fun `the access tags follow the character tags, as the frontend's two lists do`() {
        val groups = VenueCharacterTag.entries.map { it.group }
        groups shouldBe groups.sorted()
        VenueCharacterTag.WHEELCHAIR_LEVELS.forEach { it.group shouldBe VenueTagGroup.ACCESS }
    }
}
