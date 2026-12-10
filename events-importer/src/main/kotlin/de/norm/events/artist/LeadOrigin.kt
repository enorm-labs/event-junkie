package de.norm.events.artist

/** The values of `artist.description_alt_origin` (V344, #1861). */
object LeadOrigin {
    /** The other wiki's own article on the ensemble. */
    const val WIKIPEDIA = "WIKIPEDIA"

    /** A machine translation of the primary lead, made where the other wiki has no article. */
    const val MACHINE = "MACHINE"
}
