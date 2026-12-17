package de.norm.events.account

import de.norm.events.common.required
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.UUID

/**
 * The rows of `accounts.calendar_token` (V361, V363): the secret behind each account's private calendar feed (#4023), and
 * its hash, by which the feed finds the row. A row made before V363 holds the hash alone (#6771).
 */
@Component
class CalendarTokenStore(
    private val db: DatabaseClient
) {
    /** Stores [token] as the account's one link, replacing the old one. */
    suspend fun replace(
        accountId: UUID,
        token: String,
        now: Instant
    ) {
        db
            .sql(
                "INSERT INTO accounts.calendar_token (account_id, token, token_hash, created_at) VALUES (:account, :token, :hash, :now) " +
                    "ON CONFLICT (account_id) DO UPDATE SET token = EXCLUDED.token, token_hash = EXCLUDED.token_hash, " +
                    "created_at = EXCLUDED.created_at"
            ).bind("account", accountId)
            .bind("token", token)
            .bind("hash", SecretTokens.hash(token))
            .bind("now", now)
            .await()
    }

    suspend fun revoke(accountId: UUID) {
        db.sql("DELETE FROM accounts.calendar_token WHERE account_id = :account").bind("account", accountId).await()
    }

    /** The account's link, or null when it has none. */
    suspend fun current(accountId: UUID): CalendarLink? =
        db
            .sql("SELECT token, created_at FROM accounts.calendar_token WHERE account_id = :account")
            .bind("account", accountId)
            .map { row -> CalendarLink(row.get("token", String::class.java), row.required("created_at", Instant::class.java)) }
            .awaitOneOrNull()

    /** The account whose link hashes to [tokenHash], or null. */
    suspend fun accountFor(tokenHash: String): UUID? =
        db
            .sql("SELECT account_id FROM accounts.calendar_token WHERE token_hash = :hash")
            .bind("hash", tokenHash)
            .map { row -> row.required("account_id", UUID::class.java) }
            .awaitOneOrNull()
}

/** An account's calendar link: [token] is null for a link made before V363, whose secret was never stored. */
data class CalendarLink(
    val token: String?,
    val createdAt: Instant
)
