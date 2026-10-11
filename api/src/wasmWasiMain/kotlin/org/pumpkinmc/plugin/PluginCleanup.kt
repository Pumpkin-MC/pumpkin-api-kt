package org.pumpkinmc.plugin

/**
 * This helper manages cleanup actions owned by your plugin.
 *
 * Register actions with [onCleanup] for state that needs an explicit release,
 * such as an external registration or a plugin cache. Actions run after the
 * unload callback, or when initialization or loading fails.
 */
class PluginCleanup internal constructor() {
    private val actions = mutableListOf<CleanupHandle>()
    private var closed = false

    /**
     * Registers [action] to run during plugin cleanup.
     *
     * Actions run in reverse registration order, so a resource can be released
     * before something it depends on. Keep the returned handle when the resource
     * might be finished with earlier. Closing it runs the action immediately.
     *
     * Each action runs at most once, even if it throws. A failed action does not
     * prevent the remaining actions from running.
     *
     * @param action cleanup operation to run
     * @return a handle for running this action early
     * @throws IllegalStateException if plugin cleanup has already started
     */
    fun onCleanup(action: () -> Unit): CleanupHandle {
        check(!closed) { "Cannot register cleanup after plugin cleanup" }
        lateinit var handle: CleanupHandle
        handle = CleanupHandle {
            actions.remove(handle)
            action()
        }
        actions.add(handle)
        return handle
    }

    /**
     * Runs the remaining actions in reverse order and prevents new registrations.
     *
     * @return the first failure, with later failures attached as suppressed exceptions
     */
    internal fun close(): Result<Unit> {
        if (closed) return Result.success(Unit)
        closed = true
        val remaining = actions.toList().asReversed()
        actions.clear()
        var failure: Throwable? = null
        for (handle in remaining) {
            try {
                handle.close()
            } catch (error: Throwable) {
                val previous = failure
                if (previous == null) failure = error
                else if (previous !== error) previous.addSuppressed(error)
            }
        }
        return failure?.let { Result.failure(it) } ?: Result.success(Unit)
    }
}

/**
 * This handle lets you run a registered cleanup action early with [close].
 *
 * The action is removed from the plugin's pending cleanup when it runs.
 */
class CleanupHandle internal constructor(private var action: (() -> Unit)?) : AutoCloseable {
    /**
     * Runs this cleanup action once.
     *
     * Repeated calls, including a call made by the action itself, do nothing. An
     * exception from the action is passed to the caller. The action is not retried.
     */
    override fun close() {
        val remaining = action ?: return
        action = null
        remaining()
    }
}

/**
 * Combines a callback result with its cleanup result.
 *
 * A callback failure stays primary. A distinct cleanup failure is attached to it
 * as a suppressed exception. If only cleanup failed, that failure is returned.
 *
 * @return the callback failure, cleanup failure, or success
 */
internal fun finishWithCleanup(result: Result<Unit>, cleanup: Result<Unit>): Result<Unit> {
    val original = result.exceptionOrNull()
    val additional = cleanup.exceptionOrNull()
    if (original != null && additional != null && original !== additional) {
        original.addSuppressed(additional)
    }
    return if (result.isFailure) result else cleanup
}
