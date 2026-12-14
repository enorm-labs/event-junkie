package de.norm.events.wikimedia

import tools.jackson.databind.JsonNode

/**
 * The facts of one Wikidata item that decide a comedian flag by name (ADR-063): its labels in every
 * language, and the item ids of its `P31` instance-of, `P106` occupation and `P27` citizenship claims.
 * Held in memory for one decision and never stored.
 */
data class WikidataPerson(
    val id: String,
    val labels: Set<String>,
    val instanceOf: Set<String>,
    val occupations: Set<String>,
    val citizenships: Set<String>
) {
    companion object {
        /** Wikidata's item for a human being, the `P31` of every person. */
        const val HUMAN = "Q5"

        /** One `wbgetentities` entity with `props=labels|claims`. */
        fun fromEntity(
            id: String,
            entity: JsonNode
        ): WikidataPerson =
            WikidataPerson(
                id = id,
                labels = entity.path("labels").mapNotNull { it.path("value").asString(null) }.toSet(),
                instanceOf = entity.itemClaims("P31"),
                occupations = entity.itemClaims("P106"),
                citizenships = entity.itemClaims("P27")
            )

        private fun JsonNode.itemClaims(property: String): Set<String> =
            path("claims")
                .path(property)
                .filter { it.path("rank").asString("") != "deprecated" }
                .mapNotNull {
                    it
                        .path("mainsnak")
                        .path("datavalue")
                        .path("value")
                        .path("id")
                        .asString(null)
                }.toSet()
    }
}
