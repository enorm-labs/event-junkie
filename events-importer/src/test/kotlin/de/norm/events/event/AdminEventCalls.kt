package de.norm.events.event

import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody
import tools.jackson.databind.node.ObjectNode

/** `GET /api/admin/events/{id}`, expected to answer 200. */
fun WebTestClient.getAdminEvent(id: Long): EventResponse =
    get()
        .uri("/api/admin/events/$id")
        .exchange()
        .expectStatus()
        .isOk
        .expectBody<EventResponse>()
        .returnResult()
        .responseBody!!

/** `PUT /api/admin/events/{id}`, expected to answer 200. */
fun WebTestClient.putAdminEvent(
    id: Long,
    request: EventRequest
): EventResponse =
    put()
        .uri("/api/admin/events/$id")
        .bodyValue(request)
        .exchange()
        .expectStatus()
        .isOk
        .expectBody<EventResponse>()
        .returnResult()
        .responseBody!!

/** `PUT /api/admin/events/{id}` with a hand-built body, for a field [EventRequest] cannot leave out or null. */
fun WebTestClient.putAdminEvent(
    id: Long,
    body: ObjectNode
): EventResponse =
    put()
        .uri("/api/admin/events/$id")
        .bodyValue(body.toString())
        .header("Content-Type", "application/json")
        .exchange()
        .expectStatus()
        .isOk
        .expectBody<EventResponse>()
        .returnResult()
        .responseBody!!
