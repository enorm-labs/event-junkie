package de.norm.events.promoter

import de.norm.events.common.checkExpect
import de.norm.events.common.writeOrDryRun
import jakarta.validation.Validator
import org.springframework.stereotype.Service
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.web.server.ServerWebInputException
import tools.jackson.databind.json.JsonMapper

/** `PATCH /api/admin/promoters/{id}` (#7765): a patch merged onto the stored promoter and saved as a PUT. */
@Service
class PromoterPatchService(
    private val promoterService: PromoterService,
    private val validator: Validator,
    private val jsonMapper: JsonMapper,
    private val transactionalOperator: TransactionalOperator
) {
    /**
     * Applies [patch] to the stored promoter and saves it through [PromoterService.update]. The merged promoter is
     * validated as a PUT body is. With [dryRun] the same write runs in a transaction rolled back at the end, so it
     * answers and stores nothing.
     *
     * @throws PromoterNotFoundException if no promoter with the given [id] exists.
     */
    suspend fun patch(
        id: Long,
        patch: PromoterPatchRequest,
        dryRun: Boolean = false
    ): PromoterResponse =
        transactionalOperator.writeOrDryRun(dryRun) {
            val stored = promoterService.findById(id)
            checkExpect(patch.expect, stored, jsonMapper)
            val merged = patch.mergedOnto(stored)
            val violations = validator.validate(merged)
            if (violations.isNotEmpty()) {
                throw ServerWebInputException(violations.joinToString("; ") { "${it.propertyPath}: ${it.message}" })
            }
            promoterService.update(id, merged)
        }
}
