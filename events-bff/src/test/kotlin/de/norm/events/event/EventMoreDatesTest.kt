package de.norm.events.event

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.r2dbc.core.await
import java.time.LocalDate

/** `GET /events/{slug}`: the other upcoming dates of the same night at the same venue, and whether it recurs (#6931). */
class EventMoreDatesTest : BaseControllerTest() {
    private val today: LocalDate = LocalDate.now(BERLIN)

    @Test
    fun `lists the night's other upcoming dates by date, with a host suffix and punctuation ignored`(): Unit =
        runBlocking {
            val orwo = insertVenue("ORWOhaus", "orwohaus")
            insertEvent(orwo, "Sound Session mit Alexio", "first", today.plusDays(3))
            insertEvent(orwo, "Sound Session mit Danny Russel", "third", today.plusDays(17))
            insertEvent(orwo, "SOUND-SESSION", "second", today.plusDays(10))

            expectMoreDates("first", "second", "third")
            expectFollowable("first", true)
        }

    @Test
    fun `leaves out other venues, other titles, past, cancelled and postponed dates`(): Unit =
        runBlocking {
            val orwo = insertVenue("ORWOhaus", "orwohaus")
            val lido = insertVenue("Lido", "lido")
            insertEvent(orwo, "Jamsession", "this", today.plusDays(1))
            insertEvent(lido, "Jamsession", "elsewhere", today.plusDays(8))
            insertEvent(orwo, "Jamsession Spezial", "other-title", today.plusDays(8))
            insertEvent(orwo, "Jamsession", "past", today.minusDays(6))
            setStatus(insertEvent(orwo, "Jamsession", "cancelled", today.plusDays(15)), "CANCELLED")
            setStatus(insertEvent(orwo, "Jamsession", "postponed", today.plusDays(22)), "POSTPONED")
            insertEvent(orwo, "Jamsession", "kept", today.plusDays(29))

            expectMoreDates("this", "kept")
            expectFollowable("this", false)
        }

    @Test
    fun `lists at most twelve`(): Unit =
        runBlocking {
            val tipi = insertVenue("Tipi", "tipi")
            (0L..20L).forEach { insertEvent(tipi, "Daily Night", "day-$it", today.plusDays(it)) }

            expectMoreDates("day-0", *(1..SeriesDatesRepository.LIMIT).map { "day-$it" }.toTypedArray())
        }

    @Test
    fun `lists a play's run but does not call it a recurring night`(): Unit =
        runBlocking {
            val schaubuehne = insertVenue("Schaubühne", "schaubuehne")
            listOf(0L, 7L, 14L).forEach { insertEvent(schaubuehne, "Fräulein Else", "else-$it", today.plusDays(it), eventType = "SHOW") }

            expectMoreDates("else-0", "else-7", "else-14")
            expectFollowable("else-0", false)
        }

    @Test
    fun `does not call back-to-back nights a recurring night`() {
        assertThat(SeriesDatesRepository.isRecurring(3, today, today.plusDays(2))).isFalse()
        assertThat(SeriesDatesRepository.isRecurring(3, today, today.plusDays(6))).isTrue()
        assertThat(SeriesDatesRepository.isRecurring(2, today, today.plusDays(30))).isFalse()
    }

    @Test
    fun `lists nothing for a one-off`(): Unit =
        runBlocking {
            insertEvent(insertVenue("Lido", "lido"), "Loreen", "loreen", today.plusDays(4))

            expectMoreDates("loreen")
            expectFollowable("loreen", false)
        }

    private fun expectMoreDates(
        slug: String,
        vararg expected: String
    ) {
        webTestClient
            .get()
            .uri("/events/$slug")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.moreDates[*].slug")
            .isEqualTo(expected.toList())
    }

    private fun expectFollowable(
        slug: String,
        followable: Boolean
    ) {
        webTestClient
            .get()
            .uri("/events/$slug")
            .exchange()
            .expectBody()
            .jsonPath("$.seriesFollowable")
            .isEqualTo(followable)
    }

    private suspend fun setStatus(
        eventId: Long,
        status: String
    ) {
        databaseClient
            .sql("UPDATE events.event SET status = :status WHERE id = :id")
            .bind("status", status)
            .bind("id", eventId)
            .await()
    }
}
