package de.norm.events.scraper

/** Where one line-up slot joins two acts. The venues differ on purpose: at VOID Club an `&` belongs to the name. */
enum class SlotJoins {
    /** The slot bills one act. */
    NONE,

    /** At a `b2b` only. */
    B2B,

    /** At a `b2b` and a ` x `. A slot with a round bracket is one act, as the bracket holds a duo's members. */
    B2B_AND_CROSS,

    /** At a `b2b`, a `feat.`, a ` x ` and a conjunction. A slot with a round bracket is one act, as the bracket holds a duo's members. */
    B2B_AND_CONJUNCTIONS,

    /** At a ` x ` and a conjunction outside brackets; the import boundary splits the `b2b`. */
    CONJUNCTIONS;

    /** The parts of [slot], each marked when a `b2b` joins it to the part before. */
    internal fun split(slot: String): List<SlotPart> =
        when (this) {
            NONE -> listOf(SlotPart(slot))
            B2B -> backToBack(slot) { listOf(it) }
            B2B_AND_CROSS -> if ('(' in slot) listOf(SlotPart(slot)) else backToBack(slot, ::splitCrossBilled)
            B2B_AND_CONJUNCTIONS -> if ('(' in slot) listOf(SlotPart(slot)) else backToBack(slot, ::splitGuestsAndConjunctions)
            CONJUNCTIONS -> splitSegmentOnConjunctions(slot).map { SlotPart(it) }
        }
}

/** One part of a line-up slot. [b2bWithPrevious] when a `b2b` joins it to the part before. */
internal data class SlotPart(
    val text: String,
    val b2bWithPrevious: Boolean = false
)

/** [slot] split at each `b2b`, then each side by [further]. The first part after a `b2b` is the one it joins. */
private fun backToBack(
    slot: String,
    further: (String) -> List<String>
): List<SlotPart> =
    slot.split(B2B_SEPARATOR).withIndex().flatMap { (side, text) ->
        further(text).mapIndexed { index, part -> SlotPart(part, b2bWithPrevious = side > 0 && index == 0) }
    }

private fun splitGuestsAndConjunctions(part: String): List<String> = splitOnFeaturedGuest(part).flatMap(::splitSegmentOnConjunctions)
