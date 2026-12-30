package de.norm.events.venue

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class SizeClassTest {
    @Test
    fun `fromCapacity puts each threshold on its own side`() {
        SizeClass.fromCapacity(SizeClass.SMALL_MAX) shouldBe SizeClass.SMALL
        SizeClass.fromCapacity(SizeClass.SMALL_MAX + 1) shouldBe SizeClass.MEDIUM
        SizeClass.fromCapacity(SizeClass.LARGE_MIN - 1) shouldBe SizeClass.MEDIUM
        SizeClass.fromCapacity(SizeClass.LARGE_MIN) shouldBe SizeClass.LARGE
    }

    @Test
    fun `fromSlug resolves every class and is null for an unknown or absent slug`() {
        SizeClass.entries.forEach { sizeClass -> SizeClass.fromSlug(sizeClass.slug) shouldBe sizeClass }
        SizeClass.fromSlug("tiny").shouldBeNull()
        SizeClass.fromSlug(null).shouldBeNull()
    }

    @Test
    fun `a capacity decides the effective class, else the stored one counts`() {
        SizeClass.effective(capacity = 3500, stored = null) shouldBe SizeClass.LARGE
        SizeClass.effective(capacity = null, stored = "small") shouldBe SizeClass.SMALL
        SizeClass.effective(capacity = null, stored = null).shouldBeNull()
    }
}
