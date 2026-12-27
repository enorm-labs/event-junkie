package de.norm.events.venue

import de.norm.events.common.checkExpect
import de.norm.events.common.writeOrDryRun
import jakarta.validation.Validator
import org.springframework.stereotype.Service
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.web.server.ServerWebInputException
import tools.jackson.databind.json.JsonMapper

/** `PATCH /api/admin/venues/{id}` (#7507): a patch merged onto the stored venue and saved as a PUT. */
@Service
class VenuePatchService(
    private val venueService: VenueService,
    private val validator: Validator,
    private val jsonMapper: JsonMapper,
    private val transactionalOperator: TransactionalOperator
) {
    /**
     * Applies [patch] to the stored venue and saves it through [VenueService.update], so the slug and the
     * derived programme follow the PUT's rules. The merged venue is validated as a PUT body is: a blank name is a 400.
     * With [dryRun] the same write runs in a transaction rolled back at the end, so it answers and stores nothing (#7511).
     *
     * @throws VenueNotFoundException if no venue with the given [id] exists.
     */
    suspend fun patch(
        id: Long,
        patch: VenuePatchRequest,
        dryRun: Boolean = false
    ): VenueResponse =
        transactionalOperator.writeOrDryRun(dryRun) {
            val stored = venueService.findById(id)
            checkExpect(patch.expect, stored, jsonMapper)
            val merged = patch.mergedOnto(stored)
            val violations = validator.validate(merged)
            if (violations.isNotEmpty()) {
                throw ServerWebInputException(violations.joinToString("; ") { "${it.propertyPath}: ${it.message}" })
            }
            venueService.update(id, merged)
        }
}
