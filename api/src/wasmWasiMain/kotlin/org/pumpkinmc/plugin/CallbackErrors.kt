package org.pumpkinmc.plugin

import org.pumpkinmc.api.Logging

private val reportedUnhandled = mutableSetOf<String>()

/**
 * Logs a failure from a plugin callback.
 *
 * A trap kills the whole plugin instance, so the export bridge reports failures and returns
 * a benign result instead. Logging errors are swallowed so reporting never causes a second failure.
 */
internal fun reportCallbackFailure(callback: String, failure: Throwable) {
    val detail = failure.message ?: failure::class.simpleName ?: "unknown error"
    log("Plugin callback $callback failed: $detail")
}

/**
 * Logs that Pumpkin invoked a callback the plugin never implemented.
 *
 * This is reported once per callback, because per-tick callbacks would otherwise flood the log.
 */
internal fun reportUnhandledCallback(callback: String) {
    if (!reportedUnhandled.add(callback)) return
    log(
        "Plugin callback $callback was invoked but is not implemented. " +
            "Override it, or register handlers through the managed helpers instead.",
    )
}

/** Closes every handle, ignoring failures. Closing an already closed handle does nothing. */
internal fun closeQuietly(vararg handles: AutoCloseable?) {
    for (handle in handles) {
        try {
            handle?.close()
        } catch (_: Throwable) {
            // The callback has already failed or finished. There is nothing more to do with the handle.
        }
    }
}

private fun log(message: String) {
    try {
        Logging.log(Logging.Level.ERROR, message)
    } catch (_: Throwable) {
        // Logging must never fail a callback.
    }
}
