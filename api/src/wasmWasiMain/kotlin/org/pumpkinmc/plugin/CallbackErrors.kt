package org.pumpkinmc.plugin

import org.pumpkinmc.api.Logging

private val reportedUnhandled = mutableSetOf<String>()

/**
 * Logs a failure from a plugin callback.
 *
 * The export bridge catches callback errors so they do not trap the plugin.
 * Errors while logging are ignored so reporting does not cause another failure.
 */
internal fun reportCallbackFailure(callback: String, failure: Throwable) {
    val detail = failure.message ?: failure::class.simpleName ?: "unknown error"
    log("Plugin callback $callback failed: $detail")
}

/**
 * Logs a call to a callback that has no implementation.
 *
 * Each callback is reported once so repeated calls do not fill the log.
 */
internal fun reportUnhandledCallback(callback: String) {
    if (!reportedUnhandled.add(callback)) return
    log(
        "Plugin callback $callback is not implemented. " +
            "Override it or register a callback through the plugin helpers.",
    )
}

/** Attempts to close each handle and ignores any errors. */
internal fun closeQuietly(vararg handles: AutoCloseable?) {
    for (handle in handles) {
        try {
            handle?.close()
        } catch (_: Throwable) {
            // Keep closing the remaining handles if one fails.
        }
    }
}

private fun log(message: String) {
    try {
        Logging.log(Logging.Level.ERROR, message)
    } catch (_: Throwable) {
        // Do not let a logging error escape the callback.
    }
}
