package de.norm.events.event

/**
 * [rows] with the slot cleared where fewer than two of its acts stayed, or where its acts play on different stages, and the slots
 * left numbered from 1 again. A stored slot always pairs two or more acts on one floor.
 */
fun pairedSlots(rows: List<EventArtistEntity>): List<EventArtistEntity> {
    val kept =
        rows
            .filter { it.slot != null }
            .groupBy { it.slot }
            .filterValues { members -> members.size > 1 && members.map { it.stage }.distinct().size == 1 }
            .keys
            .withIndex()
            .associate { (index, slot) -> slot to index + 1 }
    return rows.map { it.copy(slot = kept[it.slot]) }
}
