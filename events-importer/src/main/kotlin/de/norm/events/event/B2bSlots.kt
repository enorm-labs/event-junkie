package de.norm.events.event

/**
 * [rows] with the slot and its join cleared where fewer than two of its acts stayed, or where its acts play on different stages,
 * and the slots left numbered from 1 again. A stored slot always pairs two or more acts on one floor.
 *
 * A kept slot takes one join for all its acts: the first one set, else [SlotJoin.B2B], as for a slot an admin save makes (#5751).
 */
fun pairedSlots(rows: List<EventArtistEntity>): List<EventArtistEntity> {
    val kept =
        rows
            .filter { it.slot != null }
            .groupBy { it.slot }
            .filterValues { members -> members.size > 1 && members.map { it.stage }.distinct().size == 1 }
    val numbers = kept.keys.withIndex().associate { (index, slot) -> slot to index + 1 }
    val joins = kept.mapValues { (_, members) -> members.firstNotNullOfOrNull { it.slotJoin } ?: SlotJoin.B2B.name }
    return rows.map { it.copy(slot = numbers[it.slot], slotJoin = joins[it.slot]) }
}
