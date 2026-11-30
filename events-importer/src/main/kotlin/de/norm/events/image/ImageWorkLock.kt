package de.norm.events.image

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.springframework.stereotype.Component

/**
 * The one lock the image cache pass and every removal path share, so a removal never sees a hash half-written.
 *
 * In-process only, which holds because `importer.replicaCount` is pinned to 1. Not reentrant: nothing inside it may take it again (see #5714).
 */
@Component
class ImageWorkLock {
    private val mutex = Mutex()

    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
}
