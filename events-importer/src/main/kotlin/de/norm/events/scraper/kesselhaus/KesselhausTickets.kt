package de.norm.events.scraper.kesselhaus

import de.norm.events.scraper.isClosedToPublic
import de.norm.events.scraper.stringOrNull
import tools.jackson.databind.JsonNode

internal fun ticketUrlOf(tickets: List<JsonNode>): String? =
    tickets.firstNotNullOfOrNull { ticket -> ticket.stringOrNull("url")?.takeIf { it.startsWith("http") } }

/**
 * A gala whose ticket button reads `Eintritt nur für geladene Gäste` instead of linking a shop (#4422). The title is not read,
 * because a play can be called `Geschlossene Gesellschaft`.
 */
internal fun isInvitationOnly(
    tickets: List<JsonNode>,
    subtitle: String?,
    pretitle: String?
): Boolean =
    tickets.any { isClosedToPublic(it.stringOrNull("alt")) || isClosedToPublic(it.path("label").stringOrNull("title")) } ||
        isClosedToPublic(subtitle) ||
        isClosedToPublic(pretitle)
