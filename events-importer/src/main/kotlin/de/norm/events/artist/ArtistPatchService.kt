package de.norm.events.artist

import de.norm.events.common.checkExpect
import de.norm.events.common.writeOrDryRun
import jakarta.validation.Validator
import org.springframework.stereotype.Service
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.web.server.ServerWebInputException
import tools.jackson.databind.json.JsonMapper

/** `PATCH /api/admin/artists/{id}` (#7507): a patch merged onto the stored artist and saved as a PUT. */
@Service
class ArtistPatchService(
    private val artistService: ArtistService,
    private val validator: Validator,
    private val jsonMapper: JsonMapper,
    private val transactionalOperator: TransactionalOperator
) {
    /**
     * Applies [patch] to the stored artist and saves it through [ArtistService.update], so the slug, the name pin and the
     * description provenance follow the PUT's rules. The merged artist is validated as a PUT body is.
     * [homonym] goes to the update as it is.
     * With [dryRun] the same write runs in a transaction rolled back at the end, so it answers and stores nothing (#7511).
     *
     * @throws ArtistNotFoundException if no artist with the given [id] exists.
     */
    suspend fun patch(
        id: Long,
        patch: ArtistPatchRequest,
        dryRun: Boolean = false,
        homonym: Boolean = false
    ): ArtistResponse =
        transactionalOperator.writeOrDryRun(dryRun) {
            val stored = artistService.findById(id)
            checkExpect(patch.expect, stored, jsonMapper)
            val merged = patch.mergedOnto(stored)
            val violations = validator.validate(merged)
            if (violations.isNotEmpty()) {
                throw ServerWebInputException(violations.joinToString("; ") { "${it.propertyPath}: ${it.message}" })
            }
            artistService.update(id, merged, homonym)
        }
}
