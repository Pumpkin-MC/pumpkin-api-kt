package org.pumpkinmc.plugin

import kotlin.test.*
import org.pumpkinmc.api.Context
import org.pumpkinmc.api.Event
import org.pumpkinmc.api.Server

class TypedEventsTest {
    private val context = Context.Context()
    private val server = Server.Server()
    private val type = Event.EventType.PLAYER_JOIN_EVENT

    // A payload of 99 stands in for an event that arrives as a different variant.
    private val kind = EventKind<Int>(type, { Event.Event(it) }, { if (it.value == 99) null else it.value })

    private fun dispatch(events: PluginEvents, id: UInt, event: Event.Event): Event.Event =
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
        events.listen(context, kind, Event.EventPriority.LOW, blocking = true) { _, payload -> payload }
        assertEquals(listOf<Any>(type, Event.EventPriority.LOW, true), seen)
    }

    @Test fun handlerReceivesThePayloadAndItsResultIsRewrapped() = registered { events, id ->
        events.listen(context, kind) { actualServer, payload ->
            assertSame(server, actualServer)
            assertEquals(7, payload)
            payload + 1
        }
        assertEquals(8, dispatch(events, id(), Event.Event(7)).value)
    }

    @Test fun anEventOfAnotherVariantIsReturnedUnchangedWithoutCallingTheHandler() = registered { events, id ->
        var calls = 0
        events.listen(context, kind) { _, payload -> calls++; payload }
        val foreign = Event.Event(99)
        assertSame(foreign, dispatch(events, id(), foreign))
        assertEquals(0, calls)
    }

    @Test fun observeSeesThePayloadAndPassesItOnUntouched() = registered { events, id ->
        var observed = 0
        events.observe(context, kind) { _, payload -> observed = payload }
        assertEquals(5, dispatch(events, id(), Event.Event(5)).value)
        assertEquals(5, observed)
    }

    @Test fun observeRegistersANonblockingListener() {
        var blocking: Boolean? = null
        val events = PluginEvents(HandlerRegistry()) { _, _, _, _, actualBlocking -> blocking = actualBlocking }
        events.observe(context, kind) { _, _ -> }
        assertEquals(false, blocking)
    }

    @Test fun closingATypedListenerRetiresItLikeAnyOther() = registered { events, id ->
        val listener = events.listen(context, kind) { _, payload -> payload + 1 }
        val event = Event.Event(1)
        assertEquals(2, dispatch(events, id(), event).value)
        listener.close()
        assertSame(event, dispatch(events, id(), event))
    }
}
