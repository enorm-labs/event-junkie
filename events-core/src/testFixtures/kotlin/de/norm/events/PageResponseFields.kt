package de.norm.events

/**
 * The JSON field names of a `PageResponse`, which the BFF and the importer each declare (#810, #7652).
 *
 * Both APIs answer a list in this envelope, and each app's `PageResponseShapeTest` holds its copy to this list.
 */
val PAGE_RESPONSE_FIELDS = setOf("content", "page", "size", "totalElements", "totalPages")
