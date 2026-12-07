package de.norm.events.scraper

/** Where one line-up slot joins two acts. The venues differ on purpose: at VOID Club an `&` belongs to the name. */
enum class SlotJoins {
    /** The slot bills one act. */
    NONE,

    /** At a `b2b` only. */
    B2B,

    /** At a `b2b` and a ` x `. A slot with a round bracket is one act, as the bracket holds a duo's members. */
    B2B_AND_CROSS,

    /**
     * At a `b2b`, a `feat.` (which marks the guest, #5751), a ` x ` and a conjunction. A slot with a round bracket is one act,
     * as the bracket holds a duo's members.
     */
    B2B_AND_CONJUNCTIONS,

    /** At a ` x ` and a conjunction outside brackets; the import boundary splits the `b2b`. */
    CONJUNCTIONS;

    /** The parts of [slot], each marked when a `b2b` joins it to the part before. */
    internal fun split(slot: String): List<SlotPart> =
        when (this) {
            NONE -> listOf(SlotPart(slot))
            B2B -> b2bParts(slot)
            B2B_AND_CROSS -> if ('(' in slot) listOf(SlotPart(slot)) else b2bParts(slot, ::splitCrossBilled)
            B2B_AND_CONJUNCTIONS -> if ('(' in slot) listOf(SlotPart(slot)) else b2bSides(slot).flatMap { it.splitGuestsAndConjunctions() }
            CONJUNCTIONS -> splitSegmentOnConjunctions(slot).map { SlotPart(it) }
        }
}

/**
 * One part of a line-up slot. [b2bWithPrevious] when a `b2b` joins it to the part before, [featuredWithPrevious] when the part
 * before features it with a `feat.` (#5751).
 */
internal data class SlotPart(
    val text: String,
    val b2bWithPrevious: Boolean = false,
    val featuredWithPrevious: Boolean = false
)

/** [slot] split at each `b2b`, then each side by [further]. The first part after a `b2b` is the one it joins. */
internal fun b2bParts(
    slot: String,
    further: (String) -> List<String> = { listOf(it) }
): List<SlotPart> = b2bSides(slot).flatMap { it.splitFurther(further) }

private fun b2bSides(slot: String): List<SlotPart> = slot.split(B2B_SEPARATOR).mapIndexed { side, text -> SlotPart(text, b2bWithPrevious = side > 0) }

/**
 * This part cut at each `feat.`, then at each conjunction. A guest is marked [SlotPart.featuredWithPrevious] only where one act
 * stands before the first `feat.`: `Anna & Bob feat. Carla` does not say whom Carla joins (#5751).
 */
private fun SlotPart.splitGuestsAndConjunctions(): List<SlotPart> {
    val segments = splitOnFeaturedGuest(text).map(::splitSegmentOnConjunctions)
    val featuring = segments.size > 1 && segments.first().size == 1
    return segments
        .withIndex()
        .flatMap { (segment, acts) -> acts.map { SlotPart(it, featuredWithPrevious = featuring && segment > 0) } }
        .mapIndexed { index, part -> if (index == 0) part.copy(b2bWithPrevious = b2bWithPrevious) else part }
}

/** [transform] applied to the text of this part, its mark kept. */
internal fun SlotPart.mapText(transform: (String) -> String): SlotPart = copy(text = transform(text))

/** This part split further by [split], the first piece keeping the marks: a `b2b` or a `feat.` joins only the piece next to it. */
internal fun SlotPart.splitFurther(split: (String) -> List<String>): List<SlotPart> =
    split(text).mapIndexed { index, piece ->
        SlotPart(piece, b2bWithPrevious = b2bWithPrevious && index == 0, featuredWithPrevious = featuredWithPrevious && index == 0)
    }

/** The surviving parts of one slot, the first unmarked: the part a `b2b` or a `feat.` joined it to was dropped. */
internal fun List<SlotPart>.firstUnpaired(): List<SlotPart> =
    mapIndexed { index, part -> if (index == 0) part.copy(b2bWithPrevious = false, featuredWithPrevious = false) else part }

/** The surviving acts of one slot, the first unmarked: the act a `b2b` or a `feat.` joined it to was dropped. */
@JvmName("firstUnpairedActs")
internal fun List<ScrapedArtist>.firstUnpaired(): List<ScrapedArtist> =
    mapIndexed { index, act -> if (index == 0) act.copy(b2bWithPrevious = false, featuredWithPrevious = false) else act }
