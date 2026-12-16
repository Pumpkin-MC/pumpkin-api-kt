package org.pumpkinmc.plugin

/**
 * Represents a listener registered through [PluginEvents.listen].
 *
 * Keep the handle if the listener is only needed for part of your plugin's life.
 */
class EventListener internal constructor(private val closeAction: () -> Unit) {
    /**
     * Stops future calls to this Kotlin listener and releases its captured state.
     *
     * A callback already running can finish. Calling this more than once is safe.
     *
     * The current WIT contract has no unregister operation, so the listener stays
     * registered with Pumpkin. Until unload, incoming events for this ID are
     * returned unchanged without invoking your callback.
     */
    fun close() = closeAction()
}
