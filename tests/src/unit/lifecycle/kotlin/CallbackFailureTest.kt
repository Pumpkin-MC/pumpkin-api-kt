package org.pumpkinmc.plugin

import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.pumpkinmc.api.Command
import org.pumpkinmc.api.Event
import org.pumpkinmc.api.Gametest
import org.pumpkinmc.api.GametestCallbacks
import org.pumpkinmc.api.Logging
import org.pumpkinmc.api.Server
import org.pumpkinmc.api.World
import org.pumpkinmc.api.runtime.ComponentException

class CallbackFailureTest {
    private open class BarePlugin : PumpkinPlugin() {
        override fun metadata() = PluginMetadata()
    }

    private class ThrowingPlugin : BarePlugin() {
        val failure = IllegalStateException("boom")
        override fun handleEvent(eventId: UInt, server: Server.Server, event: Event.Event) = throw failure
        override fun handleTask(handlerId: UInt, server: Server.Server) = throw failure
        override fun handleCommand(
            commandId: UInt, sender: Command.CommandSender, server: Server.Server, args: Command.ConsumedArgs,
        ): Result<Int> = throw failure
        override fun handleCommandSuggestion(
            handlerId: UInt, sender: Command.CommandSender, server: Server.Server, request: Command.SuggestionRequest,
        ): Command.CommandSuggestions = throw failure
        override fun handleIpcMessage(sender: String, message: List<UByte>): Result<List<UByte>> = throw failure
        override fun handleAiGoalCanStart(goalId: UInt, server: Server.Server, entity: World.Entity): Boolean = throw failure
        override fun handleAiGoalShouldContinue(goalId: UInt, server: Server.Server, entity: World.Entity): Boolean = throw failure
        override fun handleAiGoalStart(goalId: UInt, server: Server.Server, entity: World.Entity) = throw failure
        override fun handleGeneratePhase(generatorId: UInt, phase: World.GenerationPhase, chunk: World.ChunkBuffer) = throw failure
    }

    private val bridge = PluginRootFunctionsExportsImpl.Companion

    private fun install(plugin: PumpkinPlugin) {
        Class.forName("org.pumpkinmc.plugin.PumpkinPluginKt").getDeclaredField("pluginInstance").apply {
            isAccessible = true
            set(null, null)
        }
        @Suppress("UNCHECKED_CAST")
        (Class.forName("org.pumpkinmc.plugin.CallbackErrorsKt").getDeclaredField("reportedUnhandled").apply {
            isAccessible = true
        }.get(null) as MutableSet<String>).clear()
        factoryPlugin = plugin
        factoryFailure = null
        Logging.messages.clear()
        Logging.failure = null
    }

    @BeforeEach fun reset() = install(BarePlugin())

    @Test fun unimplementedEventPassesThroughAndReleasesTheServer() {
        val server = Server.Server()
        val event = Event.Event()
        bridge.handleEvent(100u, server, event)
        assertEquals(1, event.closes)
        assertEquals(1, server.closes)
        assertEquals(1, Logging.messages.count { "handleEvent" in it && "not implemented" in it })
    }

    @Test fun unimplementedTaskReleasesTheServer() {
        val server = Server.Server()
        bridge.handleTask(5u, server)
        assertEquals(1, server.closes)
    }

    @Test fun unimplementedCommandFailsWithAWitErrorAndReleasesEveryHandle() = runBlocking<Unit> {
        val sender = Command.CommandSender()
        val server = Server.Server()
        val args = Command.ConsumedArgs()
        val failure = assertIs<ComponentException>(bridge.handleCommand(1u, sender, server, args).exceptionOrNull())
        assertIs<Command.CommandError.CommandFailed>(failure.value)
        assertEquals(listOf(1, 1, 1), listOf(sender.closes, server.closes, args.closes))
    }

    @Test fun unimplementedSuggestionsAreEmptyAndSpanTheArgument() {
        val sender = Command.CommandSender()
        val server = Server.Server()
        val suggestions = bridge.handleCommandSuggestion(
            1u, sender, server, Command.SuggestionRequest(input = "/x ab", cursor = 5u, start = 3u),
        )
        assertEquals(3u, suggestions.start)
        assertEquals(2u, suggestions.length)
        assertTrue(suggestions.values.isEmpty())
        assertEquals(listOf(1, 1), listOf(sender.closes, server.closes))
    }

    @Test fun unimplementedGoalsDoNotRunAndReleaseTheirHandles() {
        val server = Server.Server()
        val entity = World.Entity()
        assertFalse(bridge.handleAiGoalCanStart(1u, server, entity))
        assertFalse(bridge.handleAiGoalShouldContinue(1u, server, entity))
        bridge.handleAiGoalStart(1u, server, entity)
        bridge.handleAiGoalTick(1u, server, entity)
        bridge.handleAiGoalStop(1u, server, entity)
        assertEquals(5, server.closes)
        assertEquals(5, entity.closes)
    }

    @Test fun unimplementedGeneratorReleasesTheChunk() {
        val chunk = World.ChunkBuffer()
        bridge.handleGeneratePhase(1u, World.GenerationPhase.TERRAIN, chunk)
        assertEquals(1, chunk.closes)
    }

    @Test fun unimplementedCallbacksAreReportedOncePerCallback() {
        repeat(3) { bridge.handleTask(5u, Server.Server()) }
        repeat(3) { bridge.handleEvent(1u, Server.Server(), Event.Event()) }
        assertEquals(1, Logging.messages.count { "handleTask" in it })
        assertEquals(1, Logging.messages.count { "handleEvent" in it })
    }

    @Test fun aBrokenLoggerNeverFailsACallback() {
        Logging.failure = IllegalStateException("logger is down")
        val event = Event.Event()
        bridge.handleEvent(1u, Server.Server(), event)
        assertEquals(1, event.closes)
    }

    @Test fun throwingEventHandlerIsLoggedAndReleasesServer() {
        val plugin = ThrowingPlugin().also(::install)
        val server = Server.Server()
        val event = Event.Event()
        bridge.handleEvent(100u, server, event)
        assertEquals(1, event.closes)
        assertEquals(1, server.closes)
        assertTrue(Logging.messages.single().contains(plugin.failure.message!!))
    }

    @Test fun throwingTaskDoesNotEscapeAndReleasesTheServer() {
        install(ThrowingPlugin())
        val server = Server.Server()
        bridge.handleTask(5u, server)
        assertEquals(1, server.closes)
    }

    @Test fun throwingCommandBecomesACommandFailure() = runBlocking<Unit> {
        install(ThrowingPlugin())
        val sender = Command.CommandSender()
        val server = Server.Server()
        val args = Command.ConsumedArgs()
        val failure = assertIs<ComponentException>(bridge.handleCommand(1u, sender, server, args).exceptionOrNull())
        assertIs<Command.CommandError.CommandFailed>(failure.value)
        assertEquals(listOf(1, 1, 1), listOf(sender.closes, server.closes, args.closes))
    }

    @Test fun throwingSuggestionsBecomeEmpty() {
        install(ThrowingPlugin())
        val suggestions = bridge.handleCommandSuggestion(
            1u, Command.CommandSender(), Server.Server(), Command.SuggestionRequest(cursor = 4u, start = 1u),
        )
        assertTrue(suggestions.values.isEmpty())
        assertEquals(3u, suggestions.length)
    }

    @Test fun throwingIpcHandlerBecomesAStringFailure() = runBlocking<Unit> {
        install(ThrowingPlugin())
        val failure = assertIs<ComponentException>(bridge.handleIpcMessage("other", emptyList()).exceptionOrNull())
        assertIs<String>(failure.value)
    }

    @Test fun throwingGoalConditionsAreFalseAndActionsAreContained() {
        install(ThrowingPlugin())
        val server = Server.Server()
        val entity = World.Entity()
        assertFalse(bridge.handleAiGoalCanStart(1u, server, entity))
        assertFalse(bridge.handleAiGoalShouldContinue(1u, server, entity))
        bridge.handleAiGoalStart(1u, server, entity)
        assertEquals(3, server.closes)
        assertEquals(3, entity.closes)
    }

    @Test fun throwingGeneratorReleasesTheChunk() {
        install(ThrowingPlugin())
        val chunk = World.ChunkBuffer()
        bridge.handleGeneratePhase(1u, World.GenerationPhase.TERRAIN, chunk)
        assertEquals(1, chunk.closes)
    }

    @Test fun gameTestCallbacksTransferOwnedTestsAndReleaseBorrowedEntities() {
        val calls = mutableListOf<UInt>()
        val owned = Gametest.Test()
        val borrowed = World.Entity()
        install(object : BarePlugin(), GametestCallbacks {
            override fun invokeVoid(callback: Gametest.VoidCallbackId) { calls += callback.id }
            override fun invokeTest(callback: Gametest.TestCallbackId, test: Gametest.Test) {
                assertSame(owned, test)
                calls += callback.id
            }
            override fun invokeAsyncTest(callback: Gametest.AsyncTestCallbackId, test: Gametest.Test) {
                calls += callback.id
                error("GameTest failed")
            }
            override fun invokeBlockPredicate(callback: Gametest.BlockPredicateCallbackId, permutation: World.BlockState) =
                callback.id == 4u
            override fun invokeEntityPredicate(callback: Gametest.EntityPredicateCallbackId, entity: World.Entity) =
                callback.id == 5u && entity === borrowed && entity.closes == 0
        })
        val failed = Gametest.Test()
        with(GametestCallbacksImpl) {
            invokeVoid(Gametest.VoidCallbackId(1u))
            invokeTest(Gametest.TestCallbackId(2u), owned)
            invokeAsyncTest(Gametest.AsyncTestCallbackId(3u), failed)
            assertTrue(invokeBlockPredicate(Gametest.BlockPredicateCallbackId(4u), World.BlockState()))
            assertTrue(invokeEntityPredicate(Gametest.EntityPredicateCallbackId(5u), borrowed))
        }
        assertEquals(listOf(1u, 2u, 3u), calls)
        assertEquals(0, owned.closes)
        assertEquals(1, failed.closes)
        assertEquals(1, borrowed.closes)
        assertTrue(Logging.messages.single().contains("GameTest failed"))
    }

    @Test fun missingGameTestHandlerStillReleasesTheBorrow() {
        val entity = World.Entity()
        assertFalse(GametestCallbacksImpl.invokeEntityPredicate(Gametest.EntityPredicateCallbackId(1u), entity))
        assertEquals(1, entity.closes)
        assertTrue(Logging.messages.single().contains("GametestCallbacks"))
    }
}
