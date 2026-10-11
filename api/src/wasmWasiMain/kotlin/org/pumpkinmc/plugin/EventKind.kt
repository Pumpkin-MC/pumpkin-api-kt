package org.pumpkinmc.plugin

import org.pumpkinmc.api.Event

/**
 * Identifies one Pumpkin event and the data type its handlers receive.
 *
 * Use the generated constants on [Events] with [PluginEvents.listen] or [PluginEvents.observe]:
 *
 * ```kotlin
 * events.listen(context, Events.PlayerChatEvent, blocking = true) { server, chat ->
 *     chat.cancelled = chat.message.contains("spam")
 *     chat
 * }
 * ```
 *
 * A kind pairs the event's registration type with its payload. Because a handler receives and
 * returns the payload itself, it cannot return a different event variant, which Pumpkin treats as a
 * handler error.
 *
 * @param D the payload class for this event, such as `Event.PlayerChatEventData`
 */
class EventKind<D : Any> internal constructor(
    internal val type: Event.EventType,
    internal val wrap: (D) -> Event.Event,
    internal val unwrap: (Event.Event) -> D?,
) {
    override fun toString() = "EventKind($type)"
}
