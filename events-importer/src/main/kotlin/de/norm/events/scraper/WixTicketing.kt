package de.norm.events.scraper

import tools.jackson.databind.JsonNode
import java.math.BigDecimal

// The `registration` and ticket readers every Wix Events venue shares, beside the payload locator in WixEventsWarmupData.kt.

/**
 * Wix `registration.type` ordinals: `1` RSVP, `2` TICKETS, `3` EXTERNAL, `4` NO_REGISTRATION.
 *
 * Only `TICKETS` means Wix itself sells the tickets, and it is the **only** value for which the
 * `registration.ticketing` block describes reality. An event whose tickets are sold elsewhere
 * (`EXTERNAL`) still carries a `ticketing` node, but one that has no ticket definitions and
 * therefore reports `"soldOut": true` for an event that is on sale at the promoter's shop — see
 * [de.norm.events.scraper.colosseum.ColosseumOverviewPageScraper], where three of eighteen events
 * are external. Gate every read of `ticketing` on this value. A `TICKETS` event the venue never put a
 * ticket on sale for reports `"soldOut": true` the same way, so read the flag through [wixSoldOut].
 */
internal const val WIX_REGISTRATION_TICKETS = 2

/**
 * The Wix `registration.status` ordinal `OPEN_TICKETS`: Wix sells the tickets and the checkout on the
 * event's own page is open. A closed or scheduled registration has no checkout to link to.
 */
internal const val WIX_REGISTRATION_OPEN_TICKETS = 5

/** Whether Wix itself sells this event's tickets, read on its `registration` node. */
internal fun JsonNode.isSoldByWix(): Boolean = path("type").asInt(0) == WIX_REGISTRATION_TICKETS

/** This `registration` node's `ticketing` block, only when Wix sells the tickets: see [WIX_REGISTRATION_TICKETS]. */
internal fun JsonNode.wixTicketing(): JsonNode? = path("ticketing").takeIf { isSoldByWix() }

/**
 * Whether Wix reports this event sold out, read on its `registration` node. A night sold out for real keeps its ticket
 * definitions and so its `lowestTicketPrice`; a night with none, never ticketed, reports `"soldOut": true` too (#6366).
 */
internal fun JsonNode.wixSoldOut(): Boolean = wixTicketing()?.let { it.path("soldOut").asBoolean(false) && it.has("lowestTicketPrice") } == true

/** Whether Wix sells this event's tickets and its checkout is open, read on its `registration` node. */
internal fun JsonNode.isWixCheckoutOpen(): Boolean = isSoldByWix() && path("status").asInt(0) == WIX_REGISTRATION_OPEN_TICKETS

/**
 * Reads a Wix ticket price node (`{"amount": "19.30", "currency": "EUR"}`), or `null` when the
 * amount is absent or is not a number.
 *
 * The figure is Wix's checkout total: the face value plus the service fee Wix adds on top
 * (`wixFeeConfig.type: 2`), which is what a buyer pays. A ticket the venue names
 * "Standard (25€ + 2,5€ Gebühr)" is listed here at €28.19, and the face value alone is only on
 * the detail page.
 */
internal fun parseWixTicketPrice(price: JsonNode): BigDecimal? = price.stringOrNull("amount")?.toBigDecimalOrNull()

/**
 * The note for a detail page's ticket tiers, `€5.00 – €8.00`, in [wixPriceRangeNote]'s format; null for one price or none.
 */
internal fun wixTicketPriceRange(prices: List<BigDecimal>): String? {
    val low = prices.minOrNull() ?: return null
    val high = prices.max()
    return if (low.compareTo(high) == 0) null else "€${low.setScale(2)} – €${high.setScale(2)}"
}

/**
 * Builds a price note only when an event has several ticket tiers, i.e. when the lowest and
 * highest formatted prices differ (`"€12.00 – €30.00"`).
 *
 * A single-tier event — the normal case — needs no note: [ScrapedEvent.pricePresale] already
 * says everything.
 */
internal fun wixPriceRangeNote(ticketing: JsonNode): String? {
    val lowest = ticketing.stringOrNull("lowestTicketPriceFormatted")
    val highest = ticketing.stringOrNull("highestTicketPriceFormatted")
    return if (lowest != null && highest != null && lowest != highest) "$lowest – $highest" else null
}
