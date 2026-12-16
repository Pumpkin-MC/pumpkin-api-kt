package org.pumpkinmc.plugin

import kotlin.test.*
import org.pumpkinmc.api.Context
import org.pumpkinmc.api.Event
import org.pumpkinmc.api.Server

class TypedEventsTest {
    private val context = Context.Context()
    private val server = Server.Server()
    private val type = Event.EventType.PLAYER_JOIN

    private class Payload(var value: Int)
    private var writes = 0
    private val kind = EventKind<Payload>(
        type,
        { Result.success(Payload(it.value)) },
        { event, data ->
            writes++
            event.value = data.value
            Result.success(Unit)
        },
    )

    private fun dispatch(events: PluginEvents, id: UInt, event: Event.Event) =
        events.dispatch(id, server, event) { _, _, _ -> error("Unexpected manual dispatch") }

    private fun registered(block: (PluginEvents, () -> UInt) -> Unit) {
        val ids = mutableListOf<UInt>()
        val events = PluginEvents(HandlerRegistry()) { _, id, _, _, _ -> ids += id }
        block(events) { ids.last() }
    }

    @Test fun registersTheKindsEventTypeWithOptions() {
        var seen: List<Any> = emptyList()
        val events = PluginEvents(HandlerRegistry()) { _, _, actualType, priority, blocking ->
            seen = listOf(actualType, priority, blocking)
        }
        events.listen(context, kind, Event.EventPriority.LOW, blocking = true) { _, _ -> }
        assertEquals(listOf<Any>(type, Event.EventPriority.LOW, true), seen)
    }

    @Test fun blockingListenerWritesTheUpdatedPayloadOnce() = registered { events, id ->
        events.listen(context, kind, blocking = true) { actualServer, payload ->
            assertSame(server, actualServer)
            payload.value++
        }
        val event = Event.Event(7)
        dispatch(events, id(), event)
        assertEquals(8, event.value)
        assertEquals(1, writes)
    }

    @Test fun rejectedGetterSkipsTheHandlerAndReleasesTheServer() = registered { events, id ->
        val failure = IllegalStateException("wrong event type")
        val rejected = EventKind(type, { Result.failure<Payload>(failure) }, kind.write)
        events.listen(context, rejected, blocking = true) { _, _ -> fail("Unexpected callback") }
        assertSame(failure, assertFails { dispatch(events, id(), Event.Event(1)) })
        assertEquals(0, writes)
        assertEquals(1, server.closes)
    }

    @Test fun rejectedWriteReachesTheExportBridge() = registered { events, id ->
        val failure = IllegalStateException("read-only event")
        val rejected = EventKind(type, kind.read, { _, _ -> Result.failure(failure) })
        events.listen(context, rejected, blocking = true) { _, payload -> payload.value++ }
        assertSame(failure, assertFails { dispatch(events, id(), Event.Event(1)) })
        assertEquals(1, server.closes)
    }

    @Test fun observerNeverWritesBack() = registered { events, id ->
        var observed = 0
        events.observe(context, kind) { _, payload ->
            observed = payload.value
            payload.value++
        }
        val event = Event.Event(5)
        dispatch(events, id(), event)
        assertEquals(5, event.value)
        assertEquals(5, observed)
        assertEquals(0, writes)
    }

    @Test fun observeRegistersANonblockingListener() {
        var blocking: Boolean? = null
        val events = PluginEvents(HandlerRegistry()) { _, _, _, _, actualBlocking -> blocking = actualBlocking }
        events.observe(context, kind) { _, _ -> }
        assertEquals(false, blocking)
    }

    @Test fun closingATypedListenerRetiresItLikeAnyOther() = registered { events, id ->
        val listener = events.listen(context, kind, blocking = true) { _, payload -> payload.value++ }
        val event = Event.Event(1)
        dispatch(events, id(), event)
        listener.close()
        dispatch(events, id(), event)
        assertEquals(2, event.value)
        assertEquals(1, writes)
    }
}
