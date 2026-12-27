package de.norm.events.artist

import jakarta.validation.Validator
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ServerWebInputException

/** `PATCH /api/admin/artists/{id}` (#7507): a patch merged onto the stored artist and saved as a PUT. */
@Service
class ArtistPatchService(
    private val artistService: ArtistService,
    private val validator: Validator
) {
    /**
     * Applies [patch] to the stored artist and saves it through [ArtistService.update], so the slug, the name pin and the
     * description provenance follow the PUT's rules. The merged artist is validated as a PUT body is.
     *
     * @throws ArtistNotFoundException if no artist with the given [id] exists.
     */
    @Transactional
    suspend fun patch(
        id: Long,
        patch: ArtistPatchRequest
    ): ArtistResponse {
        val merged = patch.mergedOnto(artistService.findById(id))
        val violations = validator.validate(merged)
        if (violations.isNotEmpty()) {
            throw ServerWebInputException(violations.joinToString("; ") { "${it.propertyPath}: ${it.message}" })
        }
        return artistService.update(id, merged)
    }
}
