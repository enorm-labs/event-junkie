package de.norm.events.venue

import de.norm.events.common.checkExpect
import jakarta.validation.Validator
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ServerWebInputException
import tools.jackson.databind.json.JsonMapper

/** `PATCH /api/admin/venues/{id}` (#7507): a patch merged onto the stored venue and saved as a PUT. */
@Service
class VenuePatchService(
    private val venueService: VenueService,
    private val validator: Validator,
    private val jsonMapper: JsonMapper
) {
    /**
     * Applies [patch] to the stored venue and saves it through [VenueService.update], so the slug and the
     * derived programme follow the PUT's rules. The merged venue is validated as a PUT body is: a blank name is a 400.
     *
     * @throws VenueNotFoundException if no venue with the given [id] exists.
     */
    @Transactional
    suspend fun patch(
        id: Long,
        patch: VenuePatchRequest
    ): VenueResponse {
        val stored = venueService.findById(id)
        checkExpect(patch.expect, stored, jsonMapper)
        val merged = patch.mergedOnto(stored)
        val violations = validator.validate(merged)
        if (violations.isNotEmpty()) {
            throw ServerWebInputException(violations.joinToString("; ") { "${it.propertyPath}: ${it.message}" })
        }
        return venueService.update(id, merged)
    }
}
