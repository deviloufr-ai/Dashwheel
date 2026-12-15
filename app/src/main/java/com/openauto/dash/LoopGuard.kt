package com.openauto.dash

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Runs [block] over and over for as long as the coroutine lives, and again
 * after it throws: [onFailure] is told, then a [Backoff.doubling] wait from
 * [baseMs] up to [capMs], reset by the next run that returns. A cancel goes
 * through untouched.
 *
 * The phone link, the second screen and the OBD poll were each started once
 * and caught only IOException: one other exception (a crypto provider, a
 * decoder, a watcher) ended them until the launcher restarted, days later on
 * a head unit, with the tile still saying Connected.
 */
internal suspend fun guardedLoop(
    baseMs: Long,
    capMs: Long,
    onFailure: (failures: Int, e: Exception) -> Unit,
    pause: suspend (Long) -> Unit = { delay(it) },
    block: suspend () -> Unit,
) {
    var failures = 0
    while (currentCoroutineContext().isActive) {
        try {
            block()
            failures = 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failures++
            onFailure(failures, e)
            pause(Backoff.doubling(baseMs, capMs, failures))
        }
    }
}
