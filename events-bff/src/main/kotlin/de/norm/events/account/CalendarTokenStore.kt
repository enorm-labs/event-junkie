package de.norm.events.account

import de.norm.events.common.required
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.UUID

/** The rows of `accounts.calendar_token` (V361): the hash behind each account's private calendar feed (#4023). */
@Component
class CalendarTokenStore(
    private val db: DatabaseClient
) {
    /** Stores [tokenHash] as the account's one link, replacing the old one. */
    suspend fun replace(
        accountId: UUID,
        tokenHash: String,
        now: Instant
    ) {
        db
            .sql(
                "INSERT INTO accounts.calendar_token (account_id, token_hash, created_at) VALUES (:account, :hash, :now) " +
                    "ON CONFLICT (account_id) DO UPDATE SET token_hash = EXCLUDED.token_hash, created_at = EXCLUDED.created_at"
            ).bind("account", accountId)
            .bind("hash", tokenHash)
            .bind("now", now)
            .await()
    }

    suspend fun revoke(accountId: UUID) {
        db.sql("DELETE FROM accounts.calendar_token WHERE account_id = :account").bind("account", accountId).await()
    }

    /** When the account's link was made, or null when it has none. */
    suspend fun createdAt(accountId: UUID): Instant? =
        db
            .sql("SELECT created_at FROM accounts.calendar_token WHERE account_id = :account")
            .bind("account", accountId)
            .map { row -> row.required("created_at", Instant::class.java) }
            .awaitOneOrNull()

    /** The account whose link hashes to [tokenHash], or null. */
    suspend fun accountFor(tokenHash: String): UUID? =
        db
            .sql("SELECT account_id FROM accounts.calendar_token WHERE token_hash = :hash")
            .bind("hash", tokenHash)
            .map { row -> row.required("account_id", UUID::class.java) }
            .awaitOneOrNull()
}
