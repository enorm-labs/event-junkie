package de.norm.events.account

import de.norm.events.EVENTS_SCHEMA
import de.norm.events.common.required
import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitSingle
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * What a report is about (#5603), as `accounts.report.kind` (V288) stores it: the tag, the path segment of its page,
 * the table behind it and the column with its name. The BFF's `ReportKind` carries the same four.
 */
enum class ReportSubject(
    val tag: String,
    val path: String,
    val table: String,
    val nameColumn: String
) {
    EVENT("event", "events", "event", "title"),
    ARTIST("artist", "artists", "artist", "name"),
    PROMOTER("promoter", "promoters", "promoter", "name"),
    VENUE("venue", "venues", "venue", "name");

    companion object {
        fun ofPath(path: String): ReportSubject? = entries.firstOrNull { it.path == path }

        fun ofTag(tag: String): ReportSubject = entries.first { it.tag == tag }
    }
}

/** What the operator did about a report (#5308), as `accounts.notification.outcome` (V290) stores it. */
enum class ReportOutcome(
    val tag: String
) {
    FIXED("fixed"),
    UNCHANGED("unchanged");

    companion object {
        fun ofTag(tag: String): ReportOutcome? = entries.firstOrNull { it.tag == tag }
    }
}

/** How many reports a resolve deleted, and how many notes it left. */
data class Resolved(
    val resolved: Long,
    val notified: Long
)

/** True when the subject of the report aliased `r` still exists. */
internal val REPORT_SUBJECT_EXISTS =
    ReportSubject.entries.joinToString(" ", "CASE r.kind ", " END") {
        "WHEN '${it.tag}' THEN EXISTS (SELECT 1 FROM $EVENTS_SCHEMA.${it.table} x WHERE x.id = r.subject_id)"
    }

/** One report as the operator reads it, with the subject it is about. Never the reporter's address or id. */
data class ReportRow(
    val kind: ReportSubject,
    val id: Long,
    val slug: String,
    val name: String,
    /** The event's date, and its venue and source; null on the other kinds. */
    val eventDate: LocalDate?,
    val venue: String?,
    val sourceSlug: String?,
    val problems: List<String>,
    val note: String?,
    val updatedAt: Instant,
    /** Whether one of `app.reports.operator-account-ids` filed it (#7615). */
    val byOperator: Boolean
)

/**
 * The open problem reports of `accounts.report` (V288) and the `can_report` flag (#4399, #5603, #5604). The BFF writes
 * the reports; resolving one here deletes it. Qualified names, because the connection's `search_path` is `events`.
 */
@Repository
class ReportAdminStore(
    private val databaseClient: DatabaseClient,
    private val properties: ReportProperties
) {
    /** Every report whose subject still exists: events by date, then acts, promoters and venues by name. */
    suspend fun list(): List<ReportRow> =
        databaseClient
            .sql(
                """
                SELECT r.kind, r.subject_id, $SUBJECT_SLUG AS slug, $SUBJECT_NAME AS name, event.event_date,
                       v.name AS venue, s.slug AS source_slug, r.problems, r.note, r.updated_at, r.account_id
                FROM accounts.report r
                $SUBJECT_JOINS
                LEFT JOIN $EVENTS_SCHEMA.venue v ON v.id = event.venue_id
                LEFT JOIN $EVENTS_SCHEMA.event_source s ON s.id = event.event_source_id
                WHERE $SUBJECT_SLUG IS NOT NULL
                ORDER BY $KIND_ORDER, event.event_date, $SUBJECT_NAME, r.subject_id, r.updated_at DESC
                """.trimIndent()
            ).map { row, _ -> toRow(row) }
            .flow()
            .toList()

    /**
     * Resolves every report on the subject: deletes them and leaves each reporter a note under the bell with the page's
     * name, the [outcome] and the [reply] (#5308). One statement, so the notes and the delete commit together. The fix of a
     * duplicate removes the subject first, so the name stored with the report (V384) stands in for it. A report with neither
     * gets no note.
     */
    suspend fun resolve(
        kind: ReportSubject,
        id: Long,
        outcome: ReportOutcome,
        reply: String?
    ): Resolved {
        val spec =
            databaseClient
                .sql(
                    """
                    WITH gone AS (
                        DELETE FROM accounts.report WHERE kind = :kind AND subject_id = :id RETURNING account_id, subject_title
                    ), noted AS (
                        INSERT INTO accounts.notification
                            (account_id, kind, about_kind, about_id, subject_kind, subject_title, outcome, reply)
                        SELECT g.account_id, 'report', 'report', :id, :kind, COALESCE(x.${kind.nameColumn}, g.subject_title), :outcome, :reply
                        FROM gone g LEFT JOIN $EVENTS_SCHEMA.${kind.table} x ON x.id = :id
                        WHERE COALESCE(x.${kind.nameColumn}, g.subject_title) IS NOT NULL
                        RETURNING 1
                    )
                    SELECT (SELECT count(*) FROM gone) AS resolved, (SELECT count(*) FROM noted) AS notified
                    """.trimIndent()
                ).bind("kind", kind.tag)
                .bind("id", id)
                .bind("outcome", outcome.tag)
        return (if (reply == null) spec.bindNull("reply", String::class.java) else spec.bind("reply", reply))
            .map { row, _ ->
                Resolved(
                    row.required("resolved", Long::class.javaObjectType),
                    row.required("notified", Long::class.javaObjectType)
                )
            }.awaitSingle()
    }

    /** Lifts or restores the cap on open reports for the account with this address. Answers its id, or null when no account has it. */
    suspend fun setReportCapExempt(
        email: String,
        exempt: Boolean
    ): UUID? =
        databaseClient
            .sql("UPDATE accounts.account SET report_cap_exempt = :exempt WHERE lower(email) = lower(:email) RETURNING id")
            .bind("exempt", exempt)
            .bind("email", email.trim())
            .map { row, _ -> row.required("id", UUID::class.java) }
            .awaitOneOrNull()

    /** Sets the report flag on the account with this address. Answers its id, or null when no account has it. */
    suspend fun setCanReport(
        email: String,
        enabled: Boolean
    ): UUID? =
        databaseClient
            .sql("UPDATE accounts.account SET can_report = :enabled WHERE lower(email) = lower(:email) RETURNING id")
            .bind("enabled", enabled)
            .bind("email", email.trim())
            .map { row, _ -> row.required("id", UUID::class.java) }
            .awaitOneOrNull()

    private fun toRow(row: Readable) =
        ReportRow(
            kind = ReportSubject.ofTag(row.required("kind", String::class.java)),
            id = row.required("subject_id", Long::class.javaObjectType),
            slug = row.required("slug", String::class.java),
            name = row.required("name", String::class.java),
            eventDate = row.get("event_date", LocalDate::class.java),
            venue = row.get("venue", String::class.java),
            sourceSlug = row.get("source_slug", String::class.java),
            problems = row.required("problems", Array<String>::class.java).toList(),
            note = row.get("note", String::class.java),
            updatedAt = row.required("updated_at", Instant::class.java),
            byOperator = row.required("account_id", UUID::class.java) in properties.operatorAccountIds
        )

    private companion object {
        /** One LEFT JOIN per kind, aliased by its tag, so each probes its own primary key. */
        val SUBJECT_JOINS =
            ReportSubject.entries.joinToString("\n") {
                "LEFT JOIN $EVENTS_SCHEMA.${it.table} ${it.tag} ON r.kind = '${it.tag}' AND ${it.tag}.id = r.subject_id"
            }
        val SUBJECT_SLUG = ReportSubject.entries.joinToString(", ", "COALESCE(", ")") { "${it.tag}.slug" }
        val SUBJECT_NAME = ReportSubject.entries.joinToString(", ", "COALESCE(", ")") { "${it.tag}.${it.nameColumn}" }
        val KIND_ORDER = ReportSubject.entries.withIndex().joinToString(" ", "CASE r.kind ", " END") { "WHEN '${it.value.tag}' THEN ${it.index}" }
    }
}
