package de.norm.events.common

import de.norm.events.JacksonConfiguration
import de.norm.events.PAGE_RESPONSE_FIELDS
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** The admin API's page envelope has the fields the BFF's has, as the app's own mapper writes them. */
class PageResponseShapeTest {
    @Test
    fun `writes the shared page fields`() {
        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration::class.java))
            .withUserConfiguration(JacksonConfiguration::class.java)
            .run { context ->
                val json =
                    context
                        .getBean(JsonMapper::class.java)
                        .valueToTree<JsonNode>(PageResponse(listOf("a"), page = 0, size = 20, totalElements = 1, totalPages = 1))

                json.propertyNames().toSet() shouldBe PAGE_RESPONSE_FIELDS
            }
    }
}
