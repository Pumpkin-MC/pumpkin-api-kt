package org.pumpkinmc.plugin

import org.pumpkinmc.api.Event
import org.pumpkinmc.api.Server

/**
 * Registers event listeners and routes their callbacks to your Kotlin code.
 *
 * [listen] assigns callback IDs for you. Managed IDs start at
 * `0x8000_0000u` and are never reused. Direct WIT registrations must use lower IDs.
 *
 * Listeners release their Kotlin callbacks on close or plugin unload. This WIT
 * version has no host unregister operation, so closing a listener leaves its
 * host registration in place. See [EventListener.close] for the remaining behavior.
 */
class PluginEvents internal constructor(
    private val handlers: HandlerRegistry<(Server.Server, Event.Event) -> Unit>,
    private val register: (PluginContext, UInt, Event.EventType, Event.EventPriority, Boolean) -> Unit =
        { context, id, type, priority, blocking -> context.registerEvent(id, type, priority, blocking) },
) {
    private var closed = false

    /**
     * Listens for [eventType] at the given [priority].
     *
     * [handler] borrows the event until it returns. Never close or retain that
     * handle. The SDK closes the server handle after the callback. Only blocking
     * listeners can write to the event.
     *
     * Registration makes the callback available before calling the host, so events
     * can arrive during registration. A failed registration releases the callback.
     *
     * @param context caller-owned plugin context used for registration
     * @param eventType event to listen for
     * @param priority listener ordering, defaulting to [Event.EventPriority.NORMAL]
     * @param blocking whether Pumpkin waits for this listener
     * @param handler callback receiving a borrowed event
     * @return a handle that can stop this Kotlin callback
     * @throws IllegalStateException if the plugin has unloaded
     */
    fun listen(
        context: PluginContext,
        eventType: Event.EventType,
        priority: Event.EventPriority = Event.EventPriority.NORMAL,
        blocking: Boolean = false,
        handler: (Server.Server, Event.Event) -> Unit,
    ): EventListener {
        check(!closed) { "Cannot register event listeners after the plugin has unloaded" }
        val handlerId = handlers.add(handler)
        try {
            register(context, handlerId, eventType, priority, blocking)
        } catch (failure: Throwable) {
            handlers.remove(handlerId)
            throw failure
        }

        // Registration may have called back into the plugin and unloaded it.
        if (closed) handlers.remove(handlerId)
        return EventListener { handlers.remove(handlerId) }
    }

    /**
     * Listens for the event described by [kind], handing your code its typed payload.
     *
     * A blocking listener can edit the payload in place. On success, the SDK
     * transfers it back to Pumpkin. A nonblocking listener only reads the payload.
     * Close owned handles from the getter that you discard or do not transfer,
     * including when the callback fails.
     */
    fun <D : Any> listen(
        context: PluginContext,
        kind: EventKind<D>,
        priority: Event.EventPriority = Event.EventPriority.NORMAL,
        blocking: Boolean = false,
        handler: (Server.Server, D) -> Unit,
    ): EventListener = listen(context, kind.type, priority, blocking) { server, event ->
        val payload = kind.read(event).getOrThrow()
        handler(server, payload)
        if (blocking) kind.write(event, payload).getOrThrow()
    }

    /** Reads the typed payload without writing any changes back to Pumpkin. */
    fun <D : Any> observe(
        context: PluginContext,
        kind: EventKind<D>,
        priority: Event.EventPriority = Event.EventPriority.NORMAL,
        handler: (Server.Server, D) -> Unit,
    ): EventListener = listen(context, kind, priority, blocking = false, handler = handler)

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
     * Retired IDs ignore the event. Managed and retired calls
     * close their server handle. Manual handlers keep responsibility for theirs.
     */
    internal fun dispatch(
        handlerId: UInt,
        server: Server.Server,
        event: Event.Event,
        manualHandler: (UInt, Server.Server, Event.Event) -> Unit,
    ) {
        val handler = handlers[handlerId]
        when {
            handler != null -> server.use { handler(it, event) }
            handlers.wasAllocated(handlerId) -> server.close()
            else -> manualHandler(handlerId, server, event)
        }
    }
}
