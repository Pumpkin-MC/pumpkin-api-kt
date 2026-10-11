package org.pumpkinmc.plugin

import org.pumpkinmc.api.Event
import org.pumpkinmc.api.Server

/**
 * Registers event listeners and routes their callbacks to your Kotlin code.
 *
 * There are no handler IDs to assign when using [listen]. Managed IDs start at
 * `0x8000_0000u` and are never reused. Direct WIT registrations must use lower IDs.
 *
 * Listeners release their Kotlin callbacks on close or plugin unload. This WIT
 * version has no host unregister operation, so closing a listener leaves its
 * host registration in place. See [EventListener.close] for that distinction.
 */
class PluginEvents internal constructor(
    private val handlers: HandlerRegistry<suspend (Server.Server, Event.Event) -> Event.Event>,
    private val register: (PluginContext, UInt, Event.EventType, Event.EventPriority, Boolean) -> Unit =
        { context, id, type, priority, blocking -> context.registerEvent(id, type, priority, blocking) },
) {
    private var closed = false

    /**
     * Listens for [eventType] at the given [priority].
     *
     * Use [blocking] when the returned event should change or cancel the server
     * operation. A nonblocking listener can observe the event, but its return value
     * must not be relied on to change it.
     *
     * The server handle is closed when [handler] returns. Return the incoming event
     * when you have no changes to make. Resources in the returned event transfer
     * back to Pumpkin. If you discard event resources or throw, release the handles
     * you own.
     *
     * Registration makes the callback available before calling the host, so events
     * can arrive during registration. A failed registration releases the callback.
     *
     * @param context caller-owned plugin context used for registration
     * @param eventType event to listen for
     * @param priority listener ordering, defaulting to [Event.EventPriority.NORMAL]
     * @param blocking whether Pumpkin waits for this listener's event result
     * @param handler suspending callback returning the event Pumpkin should receive. Under the
     *   v0.1 ABI it must finish without suspending.
     * @return a handle that can stop this Kotlin callback
     * @throws IllegalStateException if the plugin has unloaded
     */
    fun listen(
        context: PluginContext,
        eventType: Event.EventType,
        priority: Event.EventPriority = Event.EventPriority.NORMAL,
        blocking: Boolean = false,
        handler: suspend (Server.Server, Event.Event) -> Event.Event,
    ): EventListener {
        check(!closed) { "Cannot register event listeners after plugin unload." }
        val handlerId = handlers.add(handler)
        try {
            register(context, handlerId, eventType, priority, blocking)
        } catch (failure: Throwable) {
            handlers.remove(handlerId)
            throw failure
        }

        // Unload may have reentered during registration. Do not resurrect callbacks.
        if (closed) handlers.remove(handlerId)
        return EventListener { handlers.remove(handlerId) }
    }

    /**
     * Listens for the event described by [kind], handing your code its typed payload.
     *
     * This is the preferred form of [listen]. The handler receives the event's payload and
     * returns it, so there is no event variant to match on or rebuild. With [blocking] set,
     * changes you make to the payload, such as cancelling it, apply to the server operation.
     * Return the incoming payload when you have no changes.
     *
     * Resources in the payload transfer back to Pumpkin when returned. If you discard them or
     * throw, release the handles you own. If the event somehow arrives as a different variant,
     * it is returned unchanged without calling [handler].
     *
     * @param context caller-owned plugin context used for registration
     * @param kind the event to listen for, such as `Events.PlayerChatEvent`
     * @param priority listener ordering, defaulting to [Event.EventPriority.NORMAL]
     * @param blocking whether Pumpkin applies the payload this listener returns
     * @param handler suspending callback returning the payload Pumpkin should use. Under the
     *   v0.1 ABI it must finish without suspending.
     * @return a handle that can stop this Kotlin callback
     * @throws IllegalStateException if the plugin has unloaded
     */
    fun <D : Any> listen(
        context: PluginContext,
        kind: EventKind<D>,
        priority: Event.EventPriority = Event.EventPriority.NORMAL,
        blocking: Boolean = false,
        handler: suspend (Server.Server, D) -> D,
    ): EventListener = listen(context, kind.type, priority, blocking) { server, event ->
        val payload = kind.unwrap(event)
        if (payload == null) event else kind.wrap(handler(server, payload))
    }

    /**
     * Observes the event described by [kind] without changing it.
     *
     * The listener is nonblocking and always passes the payload on untouched, so use [listen]
     * with `blocking = true` when you need to cancel or modify the event.
     *
     * @param context caller-owned plugin context used for registration
     * @param kind the event to observe
     * @param priority listener ordering, defaulting to [Event.EventPriority.NORMAL]
     * @param handler suspending callback that inspects the payload
     * @return a handle that can stop this Kotlin callback
     * @throws IllegalStateException if the plugin has unloaded
     */
    fun <D : Any> observe(
        context: PluginContext,
        kind: EventKind<D>,
        priority: Event.EventPriority = Event.EventPriority.NORMAL,
        handler: suspend (Server.Server, D) -> Unit,
    ): EventListener = listen(context, kind, priority, blocking = false) { server, payload ->
        handler(server, payload)
        payload
    }

    /**
     * Prevents new listeners and releases all locally registered callbacks.
     */
    internal fun close() {
        closed = true
        handlers.clear()
    }

    /**
     * Routes managed IDs to their listener and preserves direct WIT handler dispatch.
     *
     * Retired IDs return the incoming event unchanged. Managed and retired calls
     * close their server handle. Manual handlers keep responsibility for theirs.
     */
    internal fun dispatch(
        handlerId: UInt,
        server: Server.Server,
        event: Event.Event,
        manualHandler: (UInt, Server.Server, Event.Event) -> Event.Event,
    ): Event.Event {
        val handler = handlers[handlerId]
        return when {
            handler != null -> server.use { runCallback { handler(it, event) } }
            handlers.wasAllocated(handlerId) -> server.use { event }
            else -> manualHandler(handlerId, server, event)
        }
    }
}
