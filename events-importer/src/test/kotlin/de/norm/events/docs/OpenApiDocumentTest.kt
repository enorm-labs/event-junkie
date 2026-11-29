package de.norm.events.docs

import de.norm.events.BaseControllerTest
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.File

/**
 * The importer's OpenAPI document names itself and describes every parameter an operator types (#349). It is also
 * written to the file `scripts/api-schema-parity.sh importer` generates the admin app's types from (#5730).
 */
class OpenApiDocumentTest : BaseControllerTest() {
    private fun body(): String =
        webTestClient
            .get()
            .uri("/v3/api-docs")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody(String::class.java)
            .returnResult()
            .responseBody!!

    private fun document(): JsonNode = JsonMapper().readTree(body())

    @Test
    fun `the OpenAPI document is served and written for the schema check`() {
        val document = body()

        withClue("the document names no admin route — is springdoc scanning the controllers?") {
            document shouldContain "\"/api/admin/events\""
        }

        val target = File(System.getProperty("openapi.document").shouldNotBeNull())
        target.parentFile.mkdirs()
        target.writeText(document)
    }

    @Test
    fun `the document carries the importer's title rather than SpringDoc's default`() {
        val info = document().path("info")

        info.path("title").asString() shouldBe "Events Importer"
        info.path("version").asString() shouldBe "v1"
    }

    @Test
    fun `every path and query parameter has a description`() {
        val described = mutableListOf<String>()
        val undescribed = mutableListOf<String>()
        for ((path, item) in document().path("paths").properties()) {
            for ((method, operation) in item.properties()) {
                for (parameter in operation.path("parameters").values()) {
                    val name = "${method.uppercase()} $path ${parameter.path("name").asString()}"
                    if (parameter.path("description").asString().isBlank()) undescribed += name else described += name
                }
            }
        }

        described.shouldNotBeEmpty()
        undescribed.shouldBeEmpty()
    }

    @Test
    fun `the pick is a nullable date-time, not the Optional that carries its presence`() {
        val featuredUntil =
            document()
                .path("components")
                .path("schemas")
                .path("EventRequest")
                .path("properties")
                .path("featuredUntil")

        // OpenAPI 3.1 spells a nullable type as a list.
        featuredUntil.path("type").values().map { it.asString() } shouldBe listOf("string", "null")
        featuredUntil.path("format").asString() shouldBe "date-time"
    }

    @Test
    fun `an Optional that is not a string keeps its own type, so the admin app's generated types do not read it as one`() {
        val schemas = document().path("components").path("schemas")

        fun types(
            schema: String,
            field: String
        ) = schemas
            .path(schema)
            .path("properties")
            .path(field)
            .path("type")
            .values()
            .map { it.asString() }

        // `type = "integer"` on an Optional is dropped and the field reads as a string; `types` is kept (#5730).
        types("EventRequest", "festivalId") shouldBe listOf("integer", "null")
        types("EventPatchRequest", "festivalId") shouldBe listOf("integer", "null")
        types("EventPatchRequest", "pricePresale") shouldBe listOf("number", "null")
        types("EventPatchRequest", "priceBoxOffice") shouldBe listOf("number", "null")
    }

    @Test
    fun `a response field that holds an enum's values names them, so the admin app's generated types do`() {
        val schemas = document().path("components").path("schemas")

        fun property(
            schema: String,
            field: String
        ) = schemas.path(schema).path("properties").path(field)

        val district = property("VenueResponse", "district")
        district.path("type").values().map { it.asString() } shouldBe listOf("string", "null")
        district.path("enum").values().map { it.asString() } shouldContain "kreuzberg"
        property("VenueResponse", "venueTypes")
            .path("items")
            .path("enum")
            .values()
            .map { it.asString() } shouldContain "live-venue"
        property("InstagramDraftResponse", "status").path("enum").values().map { it.asString() } shouldBe
            listOf("PENDING", "APPROVED", "REJECTED", "NOT_AN_EVENT")
    }
}
