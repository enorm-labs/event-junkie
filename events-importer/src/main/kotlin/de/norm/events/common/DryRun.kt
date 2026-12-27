package de.norm.events.common

import io.github.oshai.kotlinlogging.KLogger
import kotlinx.coroutines.withContext
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.transaction.reactive.executeAndAwait
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** Marks a write that runs only to show its answer, in a transaction rolled back at the end (#7511). */
object DryRun : AbstractCoroutineContextElement(Key) {
    object Key : CoroutineContext.Key<DryRun>
}

/**
 * Runs [block] in one transaction. With [dryRun] the transaction is rolled back, so the normal write runs and
 * answers, and nothing stays: the dry run and the write cannot differ (#7511).
 */
suspend fun <T : Any> TransactionalOperator.writeOrDryRun(
    dryRun: Boolean,
    block: suspend () -> T
): T =
    executeAndAwait { tx ->
        if (dryRun) {
            tx.setRollbackOnly()
            withContext(DryRun) { block() }
        } else {
            block()
        }
    }

/** A change an admin write made: at INFO, or at DEBUG inside a [DryRun], which changes nothing. */
suspend fun KLogger.change(message: () -> String) {
    if (coroutineContext[DryRun.Key] == null) info(message) else debug { "Dry run: ${message()}" }
}
