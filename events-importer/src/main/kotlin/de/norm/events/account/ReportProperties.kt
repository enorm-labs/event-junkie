package de.norm.events.account

import org.springframework.boot.context.properties.ConfigurationProperties
import java.util.UUID

/** Configuration for the problem reports (#7615), bound to `app.reports` in `application.yaml`. */
@ConfigurationProperties(prefix = "app.reports")
data class ReportProperties(
    /**
     * The operator's own accounts. A report by one of them answers `byOperator`, so `/fix-events` discusses it rather
     * than drafting a reply. From the cluster secret, never committed; empty marks no report as the operator's.
     */
    val operatorAccountIds: Set<UUID> = emptySet()
) {
    /** Keeps the ids out of every log line that prints the properties. */
    override fun toString(): String = "ReportProperties(operatorAccountIds=${operatorAccountIds.size} set)"
}
