package de.norm.events.account

import de.norm.events.BaseControllerTest
import mockwebserver3.MockWebServer
import mockwebserver3.QueueDispatcher
import org.junit.jupiter.api.BeforeEach
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.util.concurrent.TimeUnit

/**
 * One MusicBrainz stand-in for the watch flow tests, so the two run in one cached context. The server outlives each class,
 * because the cached context keeps its URL. Each test starts with an empty response queue and counts only its own requests.
 */
@Suppress("AbstractClassCanBeConcreteClass") // The shared context of the classes below it; alone it tests nothing.
abstract class MusicBrainzFlowBase : BaseControllerTest() {
    private var requestsBefore = 0

    /** The requests the current test sent. */
    protected fun requests() = server.requestCount - requestsBefore

    @BeforeEach
    fun resetMusicBrainz() {
        server.dispatcher = QueueDispatcher()
        generateSequence { server.takeRequest(0, TimeUnit.SECONDS) }.forEach { }
        requestsBefore = server.requestCount
    }

    companion object {
        internal val server = MockWebServer().apply { start() }

        const val MODERAT = "2d2a7d9e-6cf0-4f2f-9d5c-4b9b1e3a7f10"
        const val OLD = "11111111-2222-4333-8444-555555555555"
        const val KNOWN = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"

        @JvmStatic
        @DynamicPropertySource
        fun musicBrainz(registry: DynamicPropertyRegistry) {
            registry.add("app.musicbrainz.url") { server.url("/ws/2/").toString() }
            registry.add("app.musicbrainz.pace") { "PT0S" }
        }
    }
}
