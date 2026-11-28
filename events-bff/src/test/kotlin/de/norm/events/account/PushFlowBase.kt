package de.norm.events.account

import de.norm.events.BaseControllerTest
import de.norm.events.push.WebPushCrypto
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/**
 * The push settings the push flow tests share, so the three run in one cached context. Each subclass keeps its own
 * `MockWebServer` as the push service: its URL goes into a subscription, not into a property.
 */
@Suppress("AbstractClassCanBeConcreteClass") // The shared context of the classes below it; alone it tests nothing.
abstract class PushFlowBase : BaseControllerTest() {
    companion object {
        /** RFC 8291's example: the application server's P-256 pair is ours, the user agent's point the browser's. */
        const val SERVER_POINT = "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8"
        const val SERVER_SCALAR = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw"
        const val BROWSER_POINT = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4"
        val BROWSER_AUTH: String = WebPushCrypto.base64Url(ByteArray(16) { it.toByte() })

        @JvmStatic
        @DynamicPropertySource
        fun push(registry: DynamicPropertyRegistry) {
            registry.add("app.push.vapid.private-key") { SERVER_SCALAR }
            registry.add("app.push.vapid.public-key") { SERVER_POINT }
            registry.add("app.push.allowed-origins") { "http://localhost,http://127.0.0.1" }
            registry.add("app.push.changes-lag") { "PT0S" }
            // The window ends on the JVM's clock and `created_at` comes from Postgres's, which can run a few ms ahead (Colima's VM).
            registry.add("app.push.new-dates-lag") { "-PT1S" }
        }
    }
}
