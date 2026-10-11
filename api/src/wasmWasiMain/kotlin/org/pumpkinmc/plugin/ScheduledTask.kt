package org.pumpkinmc.plugin

/**
 * This handle represents a task scheduled through [PluginTasks].
 *
 * Keep this handle to cancel the task early. It remains safe to use after a
 * one-shot task completes or after a repeating task has already been cancelled.
 */
class ScheduledTask internal constructor(
    private val cancelAction: () -> Unit,
) {
    /**
     * Cancels a pending one-shot task or stops future runs of a repeating task.
     *
     * The current action, if any, is allowed to finish. Repeated calls have no effect,
     * including when the first call failed to cancel the host task.
     */
    fun cancel() = cancelAction()
}
