package org.pumpkinmc.plugin

import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/**
 * Runs a suspending plugin callback to completion inside a synchronous export.
 *
 * Handler types are `suspend` so plugin code written today also fits Pumpkin's async v0.2 ABI,
 * where callbacks may wait on host work. The v0.1 ABI is synchronous, so the callback must
 * finish without actually suspending. One that does not is a plugin error, reported as an
 * [IllegalStateException] so the bridge can log it and return a harmless result.
 */
internal fun <T> runCallback(block: suspend () -> T): T {
    var outcome: Result<T>? = null
    block.startCoroutine(Continuation(EmptyCoroutineContext) { outcome = it })
    val finished = outcome ?: error(
        "A plugin callback suspended, but the v0.1 ABI cannot wait for it. " +
            "Callbacks must complete without suspending until the plugin targets v0.2.",
    )
    return finished.getOrThrow()
}
