package de.norm.events.image

import de.norm.events.BaseControllerTest
import org.junit.jupiter.api.Test

/** The routes and the response shape; [ImageRemovalServiceIntegrationTest] covers what a removal deletes. */
class CachedImageAdminControllerTest : BaseControllerTest() {
    @Test
    fun `a takedown of a venue with no cached image is a 200 reporting zero`() {
        webTestClient
            .delete()
            .uri("/api/admin/images/venues/lido")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.images")
            .isEqualTo(0)
            .jsonPath("$.objects")
            .isEqualTo(0)
            .jsonPath("$.strays")
            .isEqualTo(0)
            .jsonPath("$.deleted")
            .isEqualTo(true)
    }

    @Test
    fun `a sweep while app_images_sweep_enabled is off only reports`() {
        webTestClient
            .post()
            .uri("/api/admin/images/sweep")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.images")
            .isEqualTo(0)
            .jsonPath("$.deleted")
            .isEqualTo(false)
    }
}
