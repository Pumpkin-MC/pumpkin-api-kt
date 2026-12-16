package org.pumpkinmc.plugin

import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.pumpkinmc.api.Command
import org.pumpkinmc.api.Context
import org.pumpkinmc.api.Event
import org.pumpkinmc.api.Scheduler
import org.pumpkinmc.api.Server
import org.pumpkinmc.api.World

/** Tests the combined production bridge. Helper behavior has separate suites. */
class ManagedCleanupIntegrationTest {
    private class TestPlugin : PumpkinPlugin() {
        var initialize: () -> Unit = {}
        var load: (PluginContext) -> Result<Unit> = { Result.success(Unit) }
        var unload: (PluginContext) -> Result<Unit> = { Result.success(Unit) }
        val manualCalls = mutableListOf<String>()
        val suggestions = Command.CommandSuggestions()
        override fun metadata() = PluginMetadata()
        override fun initPlugin() = initialize()
        override fun onLoad(context: PluginContext) = load(context)
        override fun onUnload(context: PluginContext) = unload(context)
        override fun handleCommand(commandId: UInt, sender: Command.CommandSender, server: Server.Server,
            args: Command.ConsumedArgs): Result<Int> {
            manualCalls += "command:$commandId"
            return Result.success(7)
        }
        override fun handleCommandSuggestion(handlerId: UInt, sender: Command.CommandSender,
            server: Server.Server, request: Command.SuggestionRequest): Command.CommandSuggestions {
            manualCalls += "suggestion:$handlerId"
            return suggestions
        }
        override fun handleEvent(eventId: UInt, server: Server.Server, event: Event.Event) {
            manualCalls += "event:$eventId"
        }
        override fun handleTask(handlerId: UInt, server: Server.Server) { manualCalls += "task:$handlerId" }
        override fun handleAiGoalCanStart(goalId: UInt, server: Server.Server, entity: World.Entity): Boolean {
            manualCalls += "canStart:$goalId"
            return true
        }
        override fun handleAiGoalShouldContinue(goalId: UInt, server: Server.Server, entity: World.Entity): Boolean {
            manualCalls += "shouldContinue:$goalId"
            return false
        }
        override fun handleAiGoalStart(goalId: UInt, server: Server.Server, entity: World.Entity) {
            manualCalls += "start:$goalId"
        }
        override fun handleAiGoalTick(goalId: UInt, server: Server.Server, entity: World.Entity) {
            manualCalls += "tick:$goalId"
        }
        override fun handleAiGoalStop(goalId: UInt, server: Server.Server, entity: World.Entity) {
            manualCalls += "stop:$goalId"
        }
        override fun handleGeneratePhase(generatorId: UInt, phase: World.GenerationPhase, chunk: World.ChunkBuffer) {
            manualCalls += "generate:$generatorId"
        }
    }

    private lateinit var plugin: TestPlugin

    @BeforeEach fun resetComponent() {
        Class.forName("org.pumpkinmc.plugin.PumpkinPluginKt").getDeclaredField("pluginInstance").apply {
            isAccessible = true
            set(null, null)
        }
        plugin = TestPlugin()
        factoryPlugin = plugin
        factoryFailure = null
        Scheduler.cancelled.clear()
        Scheduler.nextId = 0u
    }

    private fun assertHelpersClosedOnce() {
        assertEquals(1, plugin.events.closes)
        assertEquals(1, plugin.commands.closes)
        assertEquals(1, plugin.aiGoals.closes)
        assertEquals(1, plugin.worldGenerators.closes)
        assertFailsWith<IllegalStateException> { plugin.tasks.afterTicks(1uL) {} }
    }

    private fun registerPendingTaskAndCleanup(context: PluginContext? = null, action: () -> Unit) {
        plugin.tasks.afterTicks(100uL) { fail("Retired task ran") }
        plugin.cleanup.onCleanup {
            assertHelpersClosedOnce()
            assertEquals(listOf(0u), Scheduler.cancelled)
            if (context != null) assertEquals(0, context.closes)
            action()
        }
    }

    @Test fun failedInitClosesEveryHelperBeforeUserCleanup() {
        var cleaned = 0
        val error = IllegalArgumentException("init failed")
        plugin.initialize = {
            registerPendingTaskAndCleanup { cleaned++ }
            throw error
        }
        assertSame(error, assertFailsWith<IllegalArgumentException> { PluginRootFunctionsExportsImpl.initPlugin() })
        assertEquals(1, cleaned)
        assertHelpersClosedOnce()
        plugin.closeManagedResources().getOrThrow()
        assertHelpersClosedOnce()
    }

    @Test fun returnedLoadFailureClosesEveryHelperAndThenContext() {
        val context = Context.Context()
        var cleaned = 0
        plugin.load = {
            registerPendingTaskAndCleanup(it) { cleaned++ }
            Result.failure(IllegalArgumentException("load failed"))
        }
        assertTrue(PluginRootFunctionsExportsImpl.onLoad(context).isFailure)
        assertEquals(1, cleaned)
        assertEquals(1, context.closes)
        assertHelpersClosedOnce()
    }

    @Test fun thrownLoadFailureAlsoClosesEveryHelperAndContext() {
        val context = Context.Context()
        var cleaned = 0
        plugin.load = {
            registerPendingTaskAndCleanup(it) { cleaned++ }
            throw IllegalStateException("load threw")
        }
        assertTrue(PluginRootFunctionsExportsImpl.onLoad(context).isFailure)
        assertEquals(1, cleaned)
        assertEquals(1, context.closes)
        assertHelpersClosedOnce()
    }

    @Test fun unloadClosesEveryHelperBeforeCleanupAndBothContextsAfterIt() {
        val loadContext = Context.Context()
        val unloadContext = Context.Context()
        var cleaned = 0
        plugin.load = {
            registerPendingTaskAndCleanup(it) {
                assertEquals(0, unloadContext.closes)
                cleaned++
            }
            Result.success(Unit)
        }
        plugin.unload = {
            assertEquals(0, plugin.events.closes)
            assertEquals(0, loadContext.closes)
            Result.success(Unit)
        }
        assertTrue(PluginRootFunctionsExportsImpl.onLoad(loadContext).isSuccess)
        assertTrue(PluginRootFunctionsExportsImpl.onUnload(unloadContext).isSuccess)
        assertEquals(1, cleaned)
        assertEquals(1, loadContext.closes)
        assertEquals(1, unloadContext.closes)
        plugin.unload = { Result.success(Unit) }
        assertTrue(PluginRootFunctionsExportsImpl.onUnload(Context.Context()).isSuccess)
        assertHelpersClosedOnce()
        assertEquals(listOf(0u), Scheduler.cancelled)
    }

    @Test fun failingUnloadStillClosesEveryHelper() {
        var cleaned = 0
        registerPendingTaskAndCleanup { cleaned++ }
        plugin.unload = { throw IllegalStateException("unload threw") }
        val context = Context.Context()
        assertTrue(PluginRootFunctionsExportsImpl.onUnload(context).isFailure)
        assertEquals(1, cleaned)
        assertEquals(1, context.closes)
        assertHelpersClosedOnce()
    }

    @Test fun exportsRouteThroughHelpersAndPreserveManualFallbacks() = runBlocking<Unit> {
        val server = Server.Server()
        val entity = World.Entity()
        val sender = Command.CommandSender()
        val event = Event.Event()
        assertEquals(7, PluginRootFunctionsExportsImpl.handleCommand(1u, sender, server,
            Command.ConsumedArgs()).getOrThrow())
        assertSame(plugin.suggestions, PluginRootFunctionsExportsImpl.handleCommandSuggestion(2u,
            sender, server, Command.SuggestionRequest()))
        PluginRootFunctionsExportsImpl.handleEvent(3u, server, event)
        assertEquals(1, event.closes)
        PluginRootFunctionsExportsImpl.handleTask(4u, server)
        assertTrue(PluginRootFunctionsExportsImpl.handleAiGoalCanStart(5u, server, entity))
        assertFalse(PluginRootFunctionsExportsImpl.handleAiGoalShouldContinue(5u, server, entity))
        PluginRootFunctionsExportsImpl.handleAiGoalStart(5u, server, entity)
        PluginRootFunctionsExportsImpl.handleAiGoalTick(5u, server, entity)
        PluginRootFunctionsExportsImpl.handleAiGoalStop(5u, server, entity)
        PluginRootFunctionsExportsImpl.handleGeneratePhase(6u, World.GenerationPhase.TERRAIN, World.ChunkBuffer())

        assertEquals(1, plugin.commands.executions)
        assertEquals(1, plugin.commands.suggestions)
        assertEquals(1, plugin.events.dispatches)
        assertEquals(2, plugin.aiGoals.conditions)
        assertEquals(3, plugin.aiGoals.actions)
        assertEquals(1, plugin.worldGenerators.dispatches)
        assertEquals(listOf("command:1", "suggestion:2", "event:3", "task:4", "canStart:5",
            "shouldContinue:5", "start:5", "tick:5", "stop:5", "generate:6"), plugin.manualCalls)
        assertEquals(0, server.closes)
    }

    @Test fun taskExportUsesManagedDispatchAndClosesOwnedServers() {
        var calls = 0
        plugin.tasks.afterTicks(1uL) { calls++ }
        val first = Server.Server()
        PluginRootFunctionsExportsImpl.handleTask(0x8000_0000u, first)
        val late = Server.Server()
        PluginRootFunctionsExportsImpl.handleTask(0x8000_0000u, late)
        assertEquals(1, calls)
        assertEquals(1, first.closes)
        assertEquals(1, late.closes)
        assertTrue(plugin.manualCalls.isEmpty())
    }
}
