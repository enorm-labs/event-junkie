package de.norm.events.common

import org.springframework.web.server.ServerWebInputException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.NullNode

/**
 * Checks a PATCH's `expect` against [stored], the response the GET returns, serialised by [mapper] as the GET
 * serialises it, so a caller passes back exactly what it read (#7508). A number compares by value: `12.5` matches
 * a stored `12.50`.
 *
 * @throws ServerWebInputException for a key [stored] has no property for.
 * @throws StaleExpectException for the first value that differs.
 */
fun checkExpect(
    expect: Map<String, JsonNode?>?,
    stored: Any,
    mapper: JsonMapper
) {
    if (expect.isNullOrEmpty()) return
    val row = mapper.valueToTree<JsonNode>(stored)
    expect.keys.firstOrNull { !row.has(it) }?.let {
        throw ServerWebInputException("Unknown field '$it' in expect. Accepted: ${row.propertyNames().joinToString(", ")}")
    }
    for ((field, sent) in expect) {
        val expected = sent ?: NullNode.instance
        if (!row.get(field).equals(NUMBERS_BY_VALUE, expected)) throw StaleExpectException(field, row.get(field), expected)
    }
}

private val NUMBERS_BY_VALUE =
    Comparator<JsonNode> { a, b ->
        when {
            a.isNumber && b.isNumber -> a.decimalValue().compareTo(b.decimalValue())
            a == b -> 0
            else -> 1
        }
    }
