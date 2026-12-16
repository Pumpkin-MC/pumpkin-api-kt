package org.pumpkinmc.plugin

import org.pumpkinmc.api.Event

/**
 * Pairs a Pumpkin event type with the payload passed to its callback.
 *
 * Use the generated [Events] constants with [PluginEvents.listen] or [PluginEvents.observe].
 *
 * ```kotlin
 * events.listen(context, Events.PlayerChatEvent, blocking = true) { server, chat ->
 *     chat.cancelled = chat.message.contains("spam")
 * }
 * ```
 *
 * Blocking listeners write the payload back after the callback completes.
 *
 * @param D the payload class for this event, such as `Event.PlayerChatEvent`
 */
class EventKind<D : Any> internal constructor(
    internal val type: Event.EventType,
    internal val read: (Event.Event) -> Result<D>,
    internal val write: (Event.Event, D) -> Result<Unit>,
) {
    override fun toString() = "EventKind($type)"
}
